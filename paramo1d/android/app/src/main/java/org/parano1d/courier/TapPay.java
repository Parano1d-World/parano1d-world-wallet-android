package org.parano1d.courier;

import android.annotation.SuppressLint;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattServer;
import android.bluetooth.BluetoothGattServerCallback;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.bluetooth.le.AdvertiseCallback;
import android.bluetooth.le.AdvertiseData;
import android.bluetooth.le.AdvertiseSettings;
import android.bluetooth.le.BluetoothLeAdvertiser;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanFilter;
import android.bluetooth.le.ScanResult;
import android.bluetooth.le.ScanSettings;
import android.content.Context;
import android.os.ParcelUuid;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.json.JSONObject;

/**
 * Tap to pay over Bluetooth (owner, 5 Dec: "just through Bluetooth", no NFC entitlement or fees). Works between any
 * two phones with Bluetooth LE; the iPhone side follows the same service once handed off.
 *
 * Receiver ("Get paid by tap"): enters an amount; the phone advertises TAP_SERVICE while that screen is open and
 * serves the request (REQUEST, readable): {"v":1,"type":"tap_request","request_id","address","amount","name","created_ms"}.
 *
 * Payer ("Tap to pay"): scans for TAP_SERVICE and picks the phone held against it: the strongest signal, at least
 * TOUCH_RSSI, seen twice, and clearly stronger than any other phone offering a request. It reads the request and
 * opens the normal payment review (name, address, amount and a 4-digit match code that both screens show). Nothing
 * is signed until the payer approves. The signed payment is then written to PAYMENT in the Nearby frame format
 * (4-byte length + JSON {"v":1,"type":"tap_payment","request_id","intent_hex"}); the receiver checks it pays its own
 * address at least the requested amount and answers success, or "rejected" (ATT 0x0E).
 *
 * Bluetooth only hands the signed payment over. The money moves when either phone reaches the network, and both
 * phones label it "not confirmed" until then.
 */
@SuppressLint("MissingPermission")
final class TapPay {
    static final UUID TAP_SERVICE = UUID.fromString("65D68A2D-F65A-4A18-AC79-D9DC654AE120");
    static final UUID REQUEST = UUID.fromString("65D68A2D-F65A-4A18-AC79-D9DC654AE121");
    static final UUID PAYMENT = UUID.fromString("65D68A2D-F65A-4A18-AC79-D9DC654AE122");
    /** iOS 75: phones held close (was -55, which with the iPhone's NameDrop/AirDrop on the radio took many tries). The
     *  4-digit code both people match is what protects against the wrong phone, so this only sets the speed. "Closer…"
     *  shows from CLOSER_RSSI up to TOUCH_RSSI. */
    static final int TOUCH_RSSI = -60, CLEAR_MARGIN_DB = 8, CLOSER_RSSI = -75;
    static final int ATT_UNLIKELY = 0x0E, ATT_INVALID_OFFSET = 0x07, ATT_BUSY = 0x11; // 0x11: insufficient resources (an iPhone still checking)
    /** iOS 75: a connection that doesn't answer is given up after 6 s; after a drop, wait 1.2 s before looking again (no
     *  instant loop); after 3 failed tries say what to check. The hint falls back only after 1.5 s without a close reading. */
    static final long REQUEST_LIFETIME_MS = 10 * 60_000L, CONNECT_TIMEOUT_MS = 6_000L, RETRY_DELAY_MS = 1_200L, CLOSER_HOLD_MS = 1_500L;
    static final int TRIES_BEFORE_HINT = 3;
    static final String HOLD = "Hold the phones close together.", CLOSER = "Closer…", CONNECTING = "Connecting…",
        STILL_CONNECTING = "Still connecting. Check their phone shows Get paid with the screen on.";

    interface Listener {
        /** Status for the screen; request is set once the payer has read one. */
        void changed(JSONObject tap);
        /** Receiver: a signed payment arrived for this request. Returns null when it is acceptable, else the reason. */
        String payment(JSONObject request, String intentHex);
    }

    /** The 4-digit code both screens show, so the payer can see it reached the right phone. */
    static String matchCode(String requestJson) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(requestJson.getBytes(StandardCharsets.UTF_8));
            long value = ((hash[0] & 0xffL) << 24) | ((hash[1] & 0xffL) << 16) | ((hash[2] & 0xffL) << 8) | (hash[3] & 0xffL);
            return String.format(java.util.Locale.ROOT, "%04d", value % 10_000L);
        } catch (Exception impossible) { return "0000"; }
    }
    /** The phone held against this one, or null. Readings: address -> [latest, previous] RSSI. */
    static String closest(Map<String, int[]> readings) {
        String best = null; int bestLatest = Integer.MIN_VALUE;
        for (Map.Entry<String, int[]> e : readings.entrySet()) {
            int[] r = e.getValue(); if (r[1] == Integer.MIN_VALUE) continue; // seen twice
            if (r[0] < TOUCH_RSSI || r[1] < TOUCH_RSSI || r[0] >= 0 || r[1] >= 0) continue; // both readings close
            if (r[0] > bestLatest) { bestLatest = r[0]; best = e.getKey(); }
        }
        if (best == null) return null;
        for (Map.Entry<String, int[]> e : readings.entrySet()) // any other phone nearly as close: wait (the code still protects)
            if (!e.getKey().equals(best) && e.getValue()[0] != Integer.MIN_VALUE && bestLatest - e.getValue()[0] < CLEAR_MARGIN_DB) return null;
        return best;
    }
    /** The payer's hint while looking (iOS 75): "Closer…" for a reading from CLOSER_RSSI up, else the main wording once
     *  CLOSER_HOLD_MS has passed without one; after failed tries the connecting messages stay. Null keeps the current text. */
    static String scanHint(int latestRssi, long sinceCloseMs, int attempts) {
        if (attempts >= TRIES_BEFORE_HINT) return STILL_CONNECTING;
        if (attempts > 0) return CONNECTING;
        if (latestRssi >= CLOSER_RSSI && latestRssi < TOUCH_RSSI) return CLOSER;
        if (sinceCloseMs > CLOSER_HOLD_MS) return HOLD;
        return null;
    }
    /** Validates a request read from another phone (form only; the payer still reviews and approves it). */
    static JSONObject parseRequest(byte[] bytes, long nowMs) throws Exception {
        if (bytes == null || bytes.length == 0 || bytes.length > 512) throw new Exception("That phone's request is unreadable.");
        JSONObject request = new JSONObject(new String(bytes, StandardCharsets.UTF_8));
        if (request.optInt("v") != 1 || !"tap_request".equals(request.optString("type"))) throw new Exception("That phone isn't offering a payment request.");
        if (!request.optString("request_id").matches("[0-9a-f]{32}")) throw new Exception("That phone's request is unreadable.");
        if (!WalletKeys.validAddress(request.optString("address"))) throw new Exception("That phone's request has no valid NOID address.");
        // iOS 75: "0" means "any amount" (the payer chooses it); anything else must be a plain positive amount.
        if (!request.optString("amount").matches("[0-9]{1,12}(\\.[0-9]{1,6})?") || new java.math.BigDecimal(request.getString("amount")).signum() < 0) throw new Exception("That phone's payment request isn't valid.");
        long created = request.optLong("created_ms");
        if (created <= 0 || nowMs - created > REQUEST_LIFETIME_MS || created - nowMs > 5 * 60_000L) throw new Exception("That request has expired. Ask them to start again.");
        if (request.optString("name").length() > 40) request.put("name", request.getString("name").substring(0, 40));
        return request;
    }

    private final Context context;
    private final Listener listener;
    private final ScheduledExecutorService worker = Executors.newSingleThreadScheduledExecutor(r -> new Thread(r, "tap-pay"));
    private final BluetoothAdapter adapter;
    private volatile String mode = "off", status = "";
    // Receiver
    private BluetoothGattServer server; private BluetoothLeAdvertiser advertiser; private AdvertiseCallback advertising;
    private byte[] requestBytes; private JSONObject request; private final Map<String, NearbyBle.FrameDecoder> streams = new HashMap<>();
    private JSONObject received;
    // Payer
    private BluetoothLeScanner scanner; private ScanCallback scanning; private final Map<String, int[]> readings = new HashMap<>();
    private BluetoothGatt gatt; private BluetoothGattCharacteristic paymentValue; private int pieceSize = 20;
    private JSONObject found; private String foundJson; private byte[] outgoing; private int outOffset, outPending; private String delivered;
    private int attempts; private long lastCloseMs; private boolean retrying;

    TapPay(Context context, Listener listener) {
        this.context = context.getApplicationContext(); this.listener = listener;
        BluetoothManager manager = context.getSystemService(BluetoothManager.class);
        adapter = manager == null ? null : manager.getAdapter();
    }

    JSONObject snapshot() {
        try {
            JSONObject tap = new JSONObject().put("mode", mode).put("status", status);
            if (request != null) tap.put("request", request).put("code", matchCode(new String(requestBytes, StandardCharsets.UTF_8)));
            if (received != null) tap.put("received", received);
            if (found != null) tap.put("found", found).put("code", matchCode(foundJson));
            if (delivered != null) tap.put("delivered", delivered);
            return tap;
        } catch (Exception never) { return new JSONObject(); }
    }
    private void changed(String text) { status = text; listener.changed(snapshot()); }
    /** iOS 75: the message only changes when it differs (no flicker). */
    private void show(String text) { if (text != null && !text.equals(status)) changed(text); }
    private void requireBluetooth() throws Exception {
        if (adapter == null) throw new Exception("This phone has no Bluetooth.");
        if (!adapter.isEnabled()) throw new Exception("Turn on Bluetooth to pay by tap.");
        if (!context.getPackageManager().hasSystemFeature(android.content.pm.PackageManager.FEATURE_BLUETOOTH_LE)) throw new Exception("This phone has no Bluetooth LE.");
    }

    // ---------------------------------------------------------------- receiver
    void receive(JSONObject request) throws Exception {
        requireBluetooth();
        stop();
        final byte[] bytes = ColdQR.canonical(request).getBytes(StandardCharsets.UTF_8); // sorted keys, as the iPhone serves it (iOS 67)
        if (bytes.length > 512) throw new Exception("Your name is too long for a tap request.");
        worker.execute(() -> {
            this.request = request; this.requestBytes = bytes; received = null; mode = "receive";
            BluetoothManager manager = context.getSystemService(BluetoothManager.class);
            server = manager.openGattServer(context, serverCallback);
            if (server == null) { changed("Couldn't start Bluetooth. Turn Bluetooth off and on, then try again."); return; }
            BluetoothGattService service = new BluetoothGattService(TAP_SERVICE, BluetoothGattService.SERVICE_TYPE_PRIMARY);
            service.addCharacteristic(new BluetoothGattCharacteristic(REQUEST, BluetoothGattCharacteristic.PROPERTY_READ, BluetoothGattCharacteristic.PERMISSION_READ));
            service.addCharacteristic(new BluetoothGattCharacteristic(PAYMENT, BluetoothGattCharacteristic.PROPERTY_WRITE, BluetoothGattCharacteristic.PERMISSION_WRITE));
            if (!server.addService(service)) changed("Couldn't start Bluetooth. Turn Bluetooth off and on, then try again.");
            else changed("Starting…");
        });
    }
    private void advertise() {
        advertiser = adapter.getBluetoothLeAdvertiser();
        if (advertiser == null) { changed("This phone can't offer a tap request (Bluetooth advertising isn't supported)."); return; }
        advertising = new AdvertiseCallback() {
            @Override public void onStartSuccess(AdvertiseSettings settings) { worker.execute(() -> changed("Ready. " + HOLD)); }
            @Override public void onStartFailure(int code) { worker.execute(() -> changed("Couldn't offer the request over Bluetooth (" + code + "). Try again.")); }
        };
        AdvertiseSettings settings = new AdvertiseSettings.Builder().setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY)
            .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_LOW).setConnectable(true).setTimeout(0).build();
        AdvertiseData data = new AdvertiseData.Builder().addServiceUuid(new ParcelUuid(TAP_SERVICE)).setIncludeDeviceName(false).build();
        try { advertiser.startAdvertising(settings, data, advertising); } catch (Throwable failed) { changed("Couldn't offer the request over Bluetooth. Try again."); }
    }
    private final BluetoothGattServerCallback serverCallback = new BluetoothGattServerCallback() {
        @Override public void onServiceAdded(int code, BluetoothGattService service) {
            worker.execute(() -> { if (!"receive".equals(mode) || service == null || !TAP_SERVICE.equals(service.getUuid())) return;
                if (code == BluetoothGatt.GATT_SUCCESS) advertise(); else changed("Couldn't start Bluetooth (" + code + ")."); });
        }
        @Override public void onCharacteristicReadRequest(BluetoothDevice device, int requestId, int offset, BluetoothGattCharacteristic characteristic) {
            worker.execute(() -> {
                if (!"receive".equals(mode) || characteristic == null || !REQUEST.equals(characteristic.getUuid()) || requestBytes == null) { respond(device, requestId, ATT_UNLIKELY, 0, null); return; }
                if (offset > requestBytes.length) { respond(device, requestId, ATT_INVALID_OFFSET, offset, null); return; }
                respond(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, Arrays.copyOfRange(requestBytes, offset, requestBytes.length));
                changed("Their phone is reading your request…");
            });
        }
        @Override public void onCharacteristicWriteRequest(BluetoothDevice device, int requestId, BluetoothGattCharacteristic characteristic, boolean prepared, boolean responseNeeded, int offset, byte[] value) {
            worker.execute(() -> paymentPiece(device, requestId, characteristic, prepared, offset, value));
        }
        @Override public void onConnectionStateChange(BluetoothDevice device, int state, int newState) {
            if (newState == BluetoothProfile.STATE_DISCONNECTED) worker.execute(() -> streams.remove(device.getAddress()));
        }
    };
    private void respond(BluetoothDevice device, int requestId, int code, int offset, byte[] value) {
        try { if (server != null) server.sendResponse(device, requestId, code, offset, value); } catch (Throwable ignored) { }
    }
    private void paymentPiece(BluetoothDevice device, int requestId, BluetoothGattCharacteristic characteristic, boolean prepared, int offset, byte[] value) {
        String address = device.getAddress();
        if (!"receive".equals(mode) || prepared || offset != 0 || characteristic == null || !PAYMENT.equals(characteristic.getUuid()) || value == null || value.length > 512) { respond(device, requestId, ATT_UNLIKELY, 0, null); return; }
        if (received != null) { respond(device, requestId, BluetoothGatt.GATT_SUCCESS, 0, null); return; } // a repeat after success: already have it
        try {
            NearbyBle.FrameDecoder decoder = streams.computeIfAbsent(address, k -> new NearbyBle.FrameDecoder());
            List<byte[]> frames = decoder.feed(value);
            if (frames.isEmpty()) { respond(device, requestId, BluetoothGatt.GATT_SUCCESS, 0, null); return; }
            streams.remove(address);
            JSONObject payment = new JSONObject(new String(frames.get(0), StandardCharsets.UTF_8));
            if (payment.optInt("v") != 1 || !"tap_payment".equals(payment.optString("type")) || !request.optString("request_id").equals(payment.optString("request_id"))
                || !payment.optString("intent_hex").matches("[0-9a-f]{2,4000000}")) { respond(device, requestId, ATT_UNLIKELY, 0, null); changed("A payment arrived that doesn't match this request."); return; }
            String problem = listener.payment(request, payment.getString("intent_hex"));
            if (problem != null) { respond(device, requestId, ATT_UNLIKELY, 0, null); changed(problem); return; }
            respond(device, requestId, BluetoothGatt.GATT_SUCCESS, 0, null);
            received = new JSONObject().put("request_id", request.getString("request_id")).put("received_ms", System.currentTimeMillis());
            stopAdvertising();
            changed("Payment received · not confirmed yet");
        } catch (Throwable broken) { streams.remove(address); respond(device, requestId, ATT_UNLIKELY, 0, null); }
    }

    // ---------------------------------------------------------------- payer
    void find() throws Exception {
        requireBluetooth();
        stop();
        worker.execute(() -> { attempts = 0; lastCloseMs = 0; scan(false); });
    }
    /** keepFound: the payment is approved but the link ended, so look for the same request again to hand it over. */
    private void scan(boolean keepFound) {
            stopScan(); closeGatt();
            mode = "pay"; readings.clear(); delivered = null;
            if (!keepFound) { found = null; foundJson = null; outgoing = null; }
            scanner = adapter.getBluetoothLeScanner();
            if (scanner == null) { changed("Couldn't use Bluetooth. Turn it off and on, then try again."); return; }
            scanning = new ScanCallback() {
                @Override public void onScanResult(int type, ScanResult result) { worker.execute(() -> seen(result)); }
                @Override public void onScanFailed(int code) { worker.execute(() -> changed("Couldn't search for the other phone (" + code + "). Try again.")); }
            };
            ScanFilter filter = new ScanFilter.Builder().setServiceUuid(new ParcelUuid(TAP_SERVICE)).build();
            ScanSettings settings = new ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build();
            try { scanner.startScan(java.util.Collections.singletonList(filter), settings, scanning); if (keepFound) changed("Hold the phones together again to hand over the payment."); else if (attempts == 0) show(HOLD); }
            catch (Throwable failed) { changed("Couldn't search for the other phone. Try again."); }
    }
    private void seen(ScanResult result) {
        if (!"pay".equals(mode) || gatt != null || found != null && outgoing == null) return;
        String address = result.getDevice().getAddress();
        int[] r = readings.computeIfAbsent(address, k -> new int[]{Integer.MIN_VALUE, Integer.MIN_VALUE});
        r[1] = r[0]; r[0] = result.getRssi();
        String closest = closest(readings);
        long now = System.currentTimeMillis();
        if (r[0] >= CLOSER_RSSI) lastCloseMs = now;
        if (closest == null) {
            if (outgoing == null) show(scanHint(r[0], now - lastCloseMs, attempts));
            return;
        }
        stopScan();
        show(outgoing != null ? "Handing the payment to their phone…" : CONNECTING);
        BluetoothDevice device = result.getDevice();
        gatt = android.os.Build.VERSION.SDK_INT >= 23 ? device.connectGatt(context, false, clientCallback, BluetoothDevice.TRANSPORT_LE) : device.connectGatt(context, false, clientCallback);
        final BluetoothGatt attempt = gatt;
        final boolean handingOver = outgoing != null;
        // A connection that never answers is given up after 6 seconds, then retried calmly.
        worker.schedule(() -> { if (gatt == attempt && (handingOver ? outOffset == 0 && outPending == 0 : found == null)) lost(handingOver); }, CONNECT_TIMEOUT_MS, TimeUnit.MILLISECONDS);
    }
    private final BluetoothGattCallback clientCallback = new BluetoothGattCallback() {
        @Override public void onConnectionStateChange(BluetoothGatt g, int code, int state) {
            worker.execute(() -> {
                if (g != gatt) return;
                if (state == BluetoothProfile.STATE_CONNECTED) { if (!g.requestMtu(517)) g.discoverServices(); }
                else if (state == BluetoothProfile.STATE_DISCONNECTED) {
                    if (outgoing != null && delivered == null) { closeGatt(); outOffset = 0; outPending = 0; scan(true); }
                    else if (found == null && "pay".equals(mode)) lost(false);
                    else closeGatt();
                }
            });
        }
        @Override public void onMtuChanged(BluetoothGatt g, int mtu, int code) {
            worker.execute(() -> { if (g != gatt) return; if (code == BluetoothGatt.GATT_SUCCESS) pieceSize = Math.max(20, Math.min(512, mtu - 3)); g.discoverServices(); });
        }
        @Override public void onServicesDiscovered(BluetoothGatt g, int code) {
            worker.execute(() -> {
                if (g != gatt) return;
                BluetoothGattService service = code == BluetoothGatt.GATT_SUCCESS ? g.getService(TAP_SERVICE) : null;
                BluetoothGattCharacteristic read = service == null ? null : service.getCharacteristic(REQUEST);
                paymentValue = service == null ? null : service.getCharacteristic(PAYMENT);
                if (read == null || paymentValue == null || !g.readCharacteristic(read)) { closeGatt(); changed("That phone isn't offering a tap request."); }
            });
        }
        @Override public void onCharacteristicRead(BluetoothGatt g, BluetoothGattCharacteristic characteristic, byte[] value, int code) { read(g, value, code); }
        @SuppressWarnings("deprecation")
        @Override public void onCharacteristicRead(BluetoothGatt g, BluetoothGattCharacteristic characteristic, int code) {
            if (android.os.Build.VERSION.SDK_INT >= 33) return;
            byte[] value = characteristic.getValue(); read(g, value == null ? null : value.clone(), code);
        }
        @Override public void onCharacteristicWrite(BluetoothGatt g, BluetoothGattCharacteristic characteristic, int code) {
            worker.execute(() -> written(g, code));
        }
    };
    private void read(BluetoothGatt g, byte[] value, int code) {
        worker.execute(() -> {
            if (g != gatt) return;
            try {
                if (code != BluetoothGatt.GATT_SUCCESS) throw new Exception("Couldn't read their request. Try again.");
                JSONObject request = parseRequest(value, System.currentTimeMillis());
                if (outgoing != null) {
                    // Handing over again: only to the phone whose request was approved.
                    if (found == null || !found.optString("request_id").equals(request.optString("request_id"))) { changed("That's a different request. Hold your phone against the phone you paid."); scan(true); return; }
                    changed("Handing the payment to their phone…"); pump(); return;
                }
                found = request; foundJson = new String(value, StandardCharsets.UTF_8); attempts = 0;
                changed("Check the code matches their screen, then review.");
            } catch (Exception bad) { closeGatt(); changed(bad.getMessage()); }
        });
    }
    /** A link that dropped or never answered (iOS 75): "Connecting…" stays (after 3 tries, what to check), and the
     *  phone waits RETRY_DELAY_MS before looking again, so a bad link never loops many times a second. */
    private void lost(boolean handingOver) {
        closeGatt(); readings.clear(); attempts++;
        if (!handingOver) show(attempts >= TRIES_BEFORE_HINT ? STILL_CONNECTING : CONNECTING);
        if (retrying) return;
        retrying = true;
        worker.schedule(() -> { retrying = false; if ("pay".equals(mode) && gatt == null && (found == null || outgoing != null)) scan(handingOver); }, RETRY_DELAY_MS, TimeUnit.MILLISECONDS);
    }
    /** Hands the approved, signed payment to the phone whose request was read. */
    void deliver(String intentHex) throws Exception {
        if (found == null) throw new Exception("No tap request to pay.");
        final byte[] frame = NearbyBle.encode(new JSONObject().put("v", 1).put("type", "tap_payment").put("request_id", found.getString("request_id")).put("intent_hex", intentHex).toString().getBytes(StandardCharsets.UTF_8));
        worker.execute(() -> {
            outgoing = frame; outOffset = 0; outPending = 0; delivered = null;
            if (gatt == null || paymentValue == null) { scan(true); return; }
            changed("Handing the payment to their phone…"); pump();
        });
    }
    private void pump() {
        if (gatt == null || paymentValue == null || outgoing == null || outPending > 0) return;
        int length = Math.min(pieceSize, outgoing.length - outOffset); if (length <= 0) return;
        outPending = length;
        byte[] piece = Arrays.copyOfRange(outgoing, outOffset, outOffset + length);
        boolean started;
        try {
            if (android.os.Build.VERSION.SDK_INT >= 33) started = gatt.writeCharacteristic(paymentValue, piece, BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT) == android.bluetooth.BluetoothStatusCodes.SUCCESS;
            else { paymentValue.setWriteType(BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT); paymentValue.setValue(piece); started = gatt.writeCharacteristic(paymentValue); }
        } catch (Throwable broken) { started = false; }
        if (!started) { outPending = 0; worker.schedule(this::pump, 300, TimeUnit.MILLISECONDS); }
    }
    private void written(BluetoothGatt g, int code) {
        if (g != gatt || outgoing == null) return;
        // An iPhone answers "insufficient resources" while it is still checking the payment: send the same piece again shortly.
        if (code == ATT_BUSY) { outPending = 0; worker.schedule(this::pump, 500, TimeUnit.MILLISECONDS); return; }
        if (code != BluetoothGatt.GATT_SUCCESS) {
            boolean last = outOffset + outPending >= outgoing.length;
            outgoing = null; outPending = 0;
            changed(last && code == ATT_UNLIKELY ? "Their phone refused this payment (it doesn't match their request). Nothing more was sent." : "The handover was interrupted. Your payment is saved and still sends when you're online.");
            return;
        }
        outOffset += outPending; outPending = 0;
        if (outOffset >= outgoing.length) { outgoing = null; delivered = found.optString("request_id"); changed("Handed to their phone · not confirmed until it reaches the network"); closeGatt(); return; }
        pump();
    }

    // ---------------------------------------------------------------- shared
    void stop() {
        worker.execute(() -> {
            stopScan(); stopAdvertising(); closeGatt();
            if (server != null) { try { server.close(); } catch (Throwable ignored) { } server = null; }
            streams.clear(); readings.clear(); request = null; requestBytes = null; found = null; foundJson = null; outgoing = null;
            mode = "off"; status = "";
        });
    }
    private void stopScan() { if (scanner != null && scanning != null) try { scanner.stopScan(scanning); } catch (Throwable ignored) { } scanning = null; }
    private void stopAdvertising() { if (advertiser != null && advertising != null) try { advertiser.stopAdvertising(advertising); } catch (Throwable ignored) { } advertising = null; }
    private void closeGatt() { if (gatt != null) try { gatt.disconnect(); gatt.close(); } catch (Throwable ignored) { } gatt = null; paymentValue = null; }
}
