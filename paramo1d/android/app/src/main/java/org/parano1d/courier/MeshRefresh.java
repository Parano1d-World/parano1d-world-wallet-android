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
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.json.JSONObject;

/**
 * Mesh chain refresh (iOS 68 / 264 protocol, the design notes). A phone with
 * no internet whose saved balance is from an earlier payment period asks a nearby online phone for a newer verified
 * chain point and fresh proofs of its own coins. The nearby phone only carries the data: the node engine on this phone
 * checks it with the same verifier as a download from mainnet peers (wallet-native/node mesh_refresh.rs) and installs
 * it only if every check passes. Helping is off unless its owner turns it on.
 *
 * Bluetooth: service …E130, advertised only while "Refresh through a nearby phone" is open on the offline phone.
 * - …E131 (read): the request, sorted-key JSON of 512 bytes or less, valid 10 minutes.
 * - …E132 (write without response): a 4-byte big-endian length, then the chain update (at most 6 MiB).
 */
@SuppressLint("MissingPermission")
final class MeshRefresh {
    static final UUID SERVICE = UUID.fromString("65D68A2D-F65A-4A18-AC79-D9DC654AE130");
    static final UUID REQUEST = UUID.fromString("65D68A2D-F65A-4A18-AC79-D9DC654AE131");
    static final UUID DATA = UUID.fromString("65D68A2D-F65A-4A18-AC79-D9DC654AE132");
    static final int MAX_BYTES = 6 * 1024 * 1024, HELPER_LIMIT = 3, MIN_RSSI = -85;
    static final long LIFETIME_MS = 600_000L, WINDOW_MS = 600_000L;
    private static final int ATT_UNLIKELY = 0x0E, ATT_INVALID_OFFSET = 0x07;

    // ---------------------------------------------------------------- format (pure, unit-tested)
    /** The request this phone serves: sorted keys, as the iPhone encodes it. Null if it would be over 512 bytes. */
    static byte[] encodeRequest(String requestId, String owner, long haveHeight, String haveHash, String originKey, long createdMs) throws Exception {
        JSONObject r = new JSONObject().put("created_ms", createdMs).put("have_hash", haveHash).put("have_height", haveHeight)
            .put("origin_key", originKey).put("owner", owner).put("request_id", requestId).put("type", "mesh_request").put("v", 1);
        byte[] bytes = ColdQR.canonical(r).getBytes(StandardCharsets.UTF_8);
        return bytes.length <= 512 ? bytes : null;
    }
    static String newRequestId() {
        byte[] b = new byte[16]; new SecureRandom().nextBytes(b);
        StringBuilder s = new StringBuilder(); for (byte x : b) s.append(String.format("%02x", x & 255)); return s.toString();
    }
    /** A nearby phone's request, checked like iOS MeshRefresh.parse. */
    static JSONObject parseRequest(byte[] bytes, long nowMs) throws Exception {
        if (bytes == null || bytes.length > 512) throw new Exception("That phone's refresh request couldn't be read.");
        JSONObject r;
        try { r = new JSONObject(new String(bytes, StandardCharsets.UTF_8)); } catch (Exception bad) { throw new Exception("That phone's refresh request couldn't be read."); }
        String id = r.optString("request_id"), owner = r.optString("owner"), hash = r.optString("have_hash"), origin = r.optString("origin_key", "");
        long have = r.optLong("have_height", 0), created = r.optLong("created_ms", 0);
        if (r.optInt("v") != 1 || !"mesh_request".equals(r.optString("type")) || !id.matches("[0-9a-fA-F]{32}") || !owner.matches("o1[0-9a-z]{20,126}")
            || !hash.matches("[0-9a-fA-F]{64}") || !origin.matches("[0-9a-fA-F]{0,64}") || have <= 0 || !(r.opt("have_height") instanceof Number) || !(r.opt("created_ms") instanceof Number))
            throw new Exception("That phone's refresh request isn't valid.");
        if (created > nowMs + 60_000L || nowMs >= created + LIFETIME_MS) throw new Exception("That refresh request has expired.");
        return r;
    }
    static byte[] frame(byte[] body) {
        byte[] out = new byte[4 + body.length]; int n = body.length;
        out[0] = (byte) (n >>> 24); out[1] = (byte) (n >>> 16); out[2] = (byte) (n >>> 8); out[3] = (byte) n;
        System.arraycopy(body, 0, out, 4, n); return out;
    }
    /** The expected body length once four bytes have arrived: 0 before then, -1 when it can't be a chain update. */
    static int expectedLength(byte[] head, int received) {
        if (received < 4) return 0;
        long n = ((head[0] & 255L) << 24) | ((head[1] & 255L) << 16) | ((head[2] & 255L) << 8) | (head[3] & 255L);
        return n > 12 && n <= MAX_BYTES ? (int) n : -1;
    }
    /** A helper serves at most HELPER_LIMIT requests in ten minutes. */
    static boolean allowed(List<Long> served, long nowMs) {
        int recent = 0; for (long at : served) if (nowMs - at < WINDOW_MS && nowMs >= at) recent++;
        return recent < HELPER_LIMIT;
    }

    // ---------------------------------------------------------------- phones
    interface Listener {
        /** Status for the screens (requester and helper). */
        void changed(JSONObject mesh);
        /** Requester: a complete chain update arrived (not yet checked). */
        void courier(byte[] body);
        /** Helper: a valid request was read. Returns false when this phone can't start an export right now. */
        boolean export(JSONObject request);
    }

    private final Context context;
    private final Listener listener;
    private final ScheduledExecutorService worker = Executors.newSingleThreadScheduledExecutor(r -> new Thread(r, "mesh-refresh"));
    private final BluetoothAdapter adapter;
    // Requester
    private volatile String state = "", failure = "";
    private volatile boolean requesting, installing;
    private volatile long refreshedHeight; private volatile int progress;
    private BluetoothGattServer server; private BluetoothLeAdvertiser advertiser; private AdvertiseCallback advertising;
    private byte[] requestBytes; private ByteArrayOutputStream buffer = new ByteArrayOutputStream(); private String sender; private int expected;
    // Helper
    private volatile boolean helping; private volatile String note = "";
    private final List<Long> served = new ArrayList<>(); private final Set<String> seen = new HashSet<>();
    private BluetoothLeScanner scanner; private ScanCallback scanning;
    private BluetoothGatt gatt; private BluetoothGattCharacteristic dataValue; private int pieceSize = 20;
    private byte[] outgoing; private int outOffset, outPending; private String exporting;

    MeshRefresh(Context context, Listener listener) {
        this.context = context.getApplicationContext(); this.listener = listener;
        BluetoothManager manager = context.getSystemService(BluetoothManager.class);
        adapter = manager == null ? null : manager.getAdapter();
    }
    JSONObject snapshot() {
        try {
            JSONObject mesh = new JSONObject().put("requesting", requesting).put("state", state).put("failure", failure).put("progress", progress)
                .put("helping", helping).put("note", note);
            if (refreshedHeight > 0) mesh.put("refreshed_height", refreshedHeight);
            synchronized (served) { int recent = 0; long now = System.currentTimeMillis(); for (long at : served) if (now - at < WINDOW_MS) recent++; mesh.put("served_recently", recent); }
            return mesh;
        } catch (Exception never) { return new JSONObject(); }
    }
    private void changed() { listener.changed(snapshot()); }
    private void requireBluetooth() throws Exception {
        if (adapter == null || !context.getPackageManager().hasSystemFeature(android.content.pm.PackageManager.FEATURE_BLUETOOTH_LE)) throw new Exception("This phone has no Bluetooth LE.");
        if (!adapter.isEnabled()) throw new Exception("Turn on Bluetooth (Airplane Mode can stay on).");
    }

    // ---------------------------------------------------------------- offline phone (requester)
    void request(byte[] bytes) throws Exception {
        requireBluetooth();
        worker.execute(() -> {
            stopRequestNow();
            requestBytes = bytes; requesting = true; installing = false; refreshedHeight = 0; progress = 0; failure = ""; buffer = new ByteArrayOutputStream(); sender = null; expected = 0;
            BluetoothManager manager = context.getSystemService(BluetoothManager.class);
            server = manager == null ? null : manager.openGattServer(context, serverCallback);
            if (server == null) { state = "Bluetooth couldn't start. Try again."; changed(); return; }
            BluetoothGattService service = new BluetoothGattService(SERVICE, BluetoothGattService.SERVICE_TYPE_PRIMARY);
            service.addCharacteristic(new BluetoothGattCharacteristic(REQUEST, BluetoothGattCharacteristic.PROPERTY_READ, BluetoothGattCharacteristic.PERMISSION_READ));
            service.addCharacteristic(new BluetoothGattCharacteristic(DATA, BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE, BluetoothGattCharacteristic.PERMISSION_WRITE));
            if (!server.addService(service)) state = "Bluetooth couldn't start. Try again."; else state = "Starting Bluetooth…";
            changed();
        });
    }
    private void advertise() {
        advertiser = adapter.getBluetoothLeAdvertiser();
        if (advertiser == null) { state = "This phone can't ask over Bluetooth (advertising isn't supported)."; changed(); return; }
        advertising = new AdvertiseCallback() {
            @Override public void onStartSuccess(AdvertiseSettings settings) { worker.execute(() -> { if (requesting) { state = "Waiting for a nearby phone that helps with refreshes…"; changed(); } }); }
            @Override public void onStartFailure(int code) { worker.execute(() -> { state = "Bluetooth couldn't start (" + code + "). Try again."; changed(); }); }
        };
        AdvertiseSettings settings = new AdvertiseSettings.Builder().setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_BALANCED)
            .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_MEDIUM).setConnectable(true).setTimeout(0).build();
        AdvertiseData data = new AdvertiseData.Builder().addServiceUuid(new ParcelUuid(SERVICE)).setIncludeDeviceName(false).build();
        try { advertiser.startAdvertising(settings, data, advertising); } catch (Throwable failed) { state = "Bluetooth couldn't start. Try again."; changed(); }
    }
    private final BluetoothGattServerCallback serverCallback = new BluetoothGattServerCallback() {
        @Override public void onServiceAdded(int code, BluetoothGattService service) {
            worker.execute(() -> { if (!requesting || service == null || !SERVICE.equals(service.getUuid())) return;
                if (code == BluetoothGatt.GATT_SUCCESS) advertise(); else { state = "Bluetooth couldn't start (" + code + "). Try again."; changed(); } });
        }
        @Override public void onCharacteristicReadRequest(BluetoothDevice device, int requestId, int offset, BluetoothGattCharacteristic characteristic) {
            worker.execute(() -> {
                if (!requesting || characteristic == null || !REQUEST.equals(characteristic.getUuid()) || requestBytes == null) { respond(device, requestId, ATT_UNLIKELY, 0, null); return; }
                if (offset > requestBytes.length) { respond(device, requestId, ATT_INVALID_OFFSET, offset, null); return; }
                respond(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, Arrays.copyOfRange(requestBytes, offset, requestBytes.length));
                if (buffer.size() == 0 && !installing) { state = "A nearby phone is preparing the update…"; changed(); }
            });
        }
        @Override public void onCharacteristicWriteRequest(BluetoothDevice device, int requestId, BluetoothGattCharacteristic characteristic, boolean prepared, boolean responseNeeded, int offset, byte[] value) {
            final byte[] piece = value == null ? null : value.clone();
            worker.execute(() -> piece(device, requestId, characteristic, prepared, responseNeeded, piece));
        }
        @Override public void onConnectionStateChange(BluetoothDevice device, int status, int newState) {
            if (newState == BluetoothProfile.STATE_DISCONNECTED) worker.execute(() -> {
                // The sender left before finishing: start over for the next phone.
                if (!installing && device.getAddress().equals(sender)) { buffer = new ByteArrayOutputStream(); sender = null; expected = 0; progress = 0;
                    if (requesting) { state = "The nearby phone stopped sending. Waiting for another try…"; changed(); } }
            });
        }
    };
    private void respond(BluetoothDevice device, int requestId, int code, int offset, byte[] value) {
        try { if (server != null) server.sendResponse(device, requestId, code, offset, value); } catch (Throwable ignored) { }
    }
    private void piece(BluetoothDevice device, int requestId, BluetoothGattCharacteristic characteristic, boolean prepared, boolean responseNeeded, byte[] value) {
        boolean ok = requesting && !installing && !prepared && characteristic != null && DATA.equals(characteristic.getUuid()) && value != null && value.length <= 512;
        if (ok) {
            // One sender at a time; another phone starts only when nothing is in progress.
            if (!device.getAddress().equals(sender)) { if (buffer.size() == 0) sender = device.getAddress(); else ok = false; }
        }
        if (responseNeeded) respond(device, requestId, ok ? BluetoothGatt.GATT_SUCCESS : ATT_UNLIKELY, 0, null);
        if (!ok) return;
        buffer.write(value, 0, value.length);
        byte[] head = buffer.size() >= 4 && expected == 0 ? Arrays.copyOf(buffer.toByteArray(), 4) : null;
        if (head != null) expected = expectedLength(head, 4);
        if (expected == 0) return;
        if (expected < 0 || buffer.size() > expected + 4) {
            buffer = new ByteArrayOutputStream(); sender = null; expected = 0; progress = 0;
            failure = "The nearby phone sent something unexpected. Waiting for another try."; changed(); return;
        }
        int now = (int) (100L * buffer.size() / (expected + 4));
        if (now != progress) { progress = now; state = "Receiving the chain update… " + now + "%"; changed(); }
        if (buffer.size() == expected + 4) {
            byte[] all = buffer.toByteArray(); byte[] body = Arrays.copyOfRange(all, 4, all.length);
            installing = true; state = "Checking the update on this phone…"; changed();
            listener.courier(body);
        }
    }
    /** The node engine's answer about the update that arrived. */
    void installed(long height) { worker.execute(() -> { installing = false; refreshedHeight = height; failure = ""; state = "Refreshed through a nearby phone"; changed(); stopRequestNow(); requesting = false; changed(); }); }
    void refused(String reason) {
        worker.execute(() -> { installing = false; buffer = new ByteArrayOutputStream(); sender = null; expected = 0; progress = 0;
            failure = reason == null || reason.isEmpty() ? "The update couldn't be checked." : reason; state = "Update refused. Your saved data is unchanged."; changed(); });
    }
    void stopRequest() { worker.execute(() -> { stopRequestNow(); requesting = false; installing = false; state = ""; failure = ""; progress = 0; changed(); }); }
    private void stopRequestNow() {
        if (advertiser != null && advertising != null) try { advertiser.stopAdvertising(advertising); } catch (Throwable ignored) { }
        advertising = null;
        if (server != null) { try { server.clearServices(); server.close(); } catch (Throwable ignored) { } server = null; }
        buffer = new ByteArrayOutputStream(); sender = null; expected = 0;
    }

    // ---------------------------------------------------------------- online phone (helper, off by default)
    /** Called every few seconds by the app: runs only while allowed (setting on, online, unlocked, not Parano1d, not cold). */
    void help(boolean allowed) {
        worker.execute(() -> {
            if (allowed && !helping) {
                if (adapter == null || !adapter.isEnabled()) return;
                scanner = adapter.getBluetoothLeScanner(); if (scanner == null) return;
                helping = true; note = ""; scan();
            } else if (!allowed && helping) { helping = false; stopScan(); closeGatt(); outgoing = null; exporting = null; }
        });
    }
    private void scan() {
        if (!helping || gatt != null || scanning != null) return;
        scanning = new ScanCallback() {
            @Override public void onScanResult(int type, ScanResult result) { worker.execute(() -> found(result)); }
            @Override public void onScanFailed(int code) { worker.execute(() -> { scanning = null; }); }
        };
        ScanFilter filter = new ScanFilter.Builder().setServiceUuid(new ParcelUuid(SERVICE)).build();
        ScanSettings settings = new ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_BALANCED).build();
        try { scanner.startScan(java.util.Collections.singletonList(filter), settings, scanning); } catch (Throwable failed) { scanning = null; }
    }
    private void found(ScanResult result) {
        int rssi = result.getRssi();
        if (!helping || gatt != null || rssi <= MIN_RSSI || rssi >= 0) return;
        synchronized (served) { if (!allowed(served, System.currentTimeMillis())) return; }
        stopScan();
        BluetoothDevice device = result.getDevice();
        gatt = android.os.Build.VERSION.SDK_INT >= 23 ? device.connectGatt(context, false, clientCallback, BluetoothDevice.TRANSPORT_LE) : device.connectGatt(context, false, clientCallback);
        final BluetoothGatt attempt = gatt;
        worker.schedule(() -> { if (gatt == attempt && exporting == null && outgoing == null) done(); }, 10, TimeUnit.SECONDS);
    }
    private final BluetoothGattCallback clientCallback = new BluetoothGattCallback() {
        @Override public void onConnectionStateChange(BluetoothGatt g, int code, int state) {
            worker.execute(() -> {
                if (g != gatt) return;
                if (state == BluetoothProfile.STATE_CONNECTED) { if (!g.requestMtu(517)) g.discoverServices(); }
                else if (state == BluetoothProfile.STATE_DISCONNECTED) done();
            });
        }
        @Override public void onMtuChanged(BluetoothGatt g, int mtu, int code) {
            worker.execute(() -> { if (g != gatt) return; if (code == BluetoothGatt.GATT_SUCCESS) pieceSize = Math.max(20, Math.min(512, mtu - 3)); g.discoverServices(); });
        }
        @Override public void onServicesDiscovered(BluetoothGatt g, int code) {
            worker.execute(() -> {
                if (g != gatt) return;
                BluetoothGattService service = code == BluetoothGatt.GATT_SUCCESS ? g.getService(SERVICE) : null;
                BluetoothGattCharacteristic read = service == null ? null : service.getCharacteristic(REQUEST);
                dataValue = service == null ? null : service.getCharacteristic(DATA);
                if (read == null || dataValue == null || !g.readCharacteristic(read)) done();
            });
        }
        @Override public void onCharacteristicRead(BluetoothGatt g, BluetoothGattCharacteristic characteristic, byte[] value, int code) { read(g, value, code); }
        @SuppressWarnings("deprecation")
        @Override public void onCharacteristicRead(BluetoothGatt g, BluetoothGattCharacteristic characteristic, int code) {
            if (android.os.Build.VERSION.SDK_INT >= 33) return;
            byte[] value = characteristic.getValue(); read(g, value == null ? null : value.clone(), code);
        }
        @Override public void onCharacteristicWrite(BluetoothGatt g, BluetoothGattCharacteristic characteristic, int code) { worker.execute(() -> written(g, code)); }
    };
    private void read(BluetoothGatt g, byte[] value, int code) {
        worker.execute(() -> {
            if (g != gatt) return;
            JSONObject request;
            try { if (code != BluetoothGatt.GATT_SUCCESS) throw new Exception("unread"); request = parseRequest(value, System.currentTimeMillis()); }
            catch (Exception bad) { done(); return; }
            String id = request.optString("request_id").toLowerCase(java.util.Locale.ROOT);
            if (seen.contains(id)) { done(); return; }
            if (!listener.export(request)) { done(); return; } // busy: the other phone keeps waiting and this one looks again soon
            seen.add(id); synchronized (served) { served.add(System.currentTimeMillis()); }
            exporting = id; note = "Preparing an update for a nearby phone…"; changed();
        });
    }
    /** The node engine's chain update for the request being served. */
    void send(String requestId, byte[] body) {
        worker.execute(() -> {
            if (gatt == null || dataValue == null || !requestId.equals(exporting) || body.length > MAX_BYTES) { exporting = null; done(); return; }
            outgoing = frame(body); outOffset = 0; outPending = 0; exporting = null;
            note = "Sending the update to a nearby phone…"; changed(); pump();
        });
    }
    void exportFailed(String requestId, String reason) {
        worker.execute(() -> { if (!requestId.equals(exporting)) return; exporting = null; note = reason == null ? "" : reason; changed(); done(); });
    }
    private void pump() {
        if (gatt == null || dataValue == null || outgoing == null || outPending > 0) return;
        int length = Math.min(pieceSize, outgoing.length - outOffset);
        if (length <= 0) return;
        outPending = length;
        byte[] piece = Arrays.copyOfRange(outgoing, outOffset, outOffset + length);
        boolean started;
        try {
            if (android.os.Build.VERSION.SDK_INT >= 33) started = gatt.writeCharacteristic(dataValue, piece, BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE) == android.bluetooth.BluetoothStatusCodes.SUCCESS;
            else { dataValue.setWriteType(BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE); dataValue.setValue(piece); started = gatt.writeCharacteristic(dataValue); }
        } catch (Throwable broken) { started = false; }
        if (!started) { outPending = 0; worker.schedule(this::pump, 50, TimeUnit.MILLISECONDS); }
    }
    /** Android reports each write-without-response once it has left for the radio: the flow control for the next piece. */
    private void written(BluetoothGatt g, int code) {
        if (g != gatt || outgoing == null) return;
        if (code != BluetoothGatt.GATT_SUCCESS) { outgoing = null; outPending = 0; note = "The nearby phone went out of range."; changed(); done(); return; }
        outOffset += outPending; outPending = 0;
        if (outOffset >= outgoing.length) {
            outgoing = null; note = "Helped a nearby phone refresh"; changed();
            final BluetoothGatt finished = g;
            worker.schedule(() -> { if (gatt == finished) done(); }, 2, TimeUnit.SECONDS); // let the last packets leave first
            return;
        }
        pump();
    }
    private void done() {
        closeGatt(); outgoing = null; outPending = 0; exporting = null;
        if (helping) worker.schedule(this::scan, 5, TimeUnit.SECONDS);
    }
    private void stopScan() { if (scanner != null && scanning != null) try { scanner.stopScan(scanning); } catch (Throwable ignored) { } scanning = null; }
    private void closeGatt() { if (gatt != null) try { gatt.disconnect(); gatt.close(); } catch (Throwable ignored) { } gatt = null; dataValue = null; }
}
