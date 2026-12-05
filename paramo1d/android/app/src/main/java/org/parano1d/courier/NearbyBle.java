package org.parano1d.courier;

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
import org.json.JSONArray;
import org.json.JSONObject;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * The iPhone Bluetooth service (iOS NearbyTransport, BLE transport v1), so Android and iPhone phones carry each other's
 * messages and payments. Each phone advertises one GATT service and also connects to others, giving two acknowledged
 * write streams. A frame is a 4-byte big-endian length followed by the untouched signed Courier envelope JSON, written
 * in pieces of at most 512 bytes (one write request each). The receiver checks the whole envelope exactly like one
 * from the relay before keeping it, and answers: success, busy (insufficient resources: the sender sends the same piece
 * again shortly) or rejected (the sender skips that packet for that phone). A link is a carrier, not a person: nothing
 * here trusts the other phone. Runs inside NearbyService, beside the Android-to-Android Bluetooth Classic link.
 */
@android.annotation.SuppressLint("MissingPermission")
final class NearbyBle {
    static final UUID SERVICE = UUID.fromString("65D68A2D-F65A-4A18-AC79-D9DC654AE110");
    static final UUID PACKET = UUID.fromString("65D68A2D-F65A-4A18-AC79-D9DC654AE111");
    /** iOS 55/251, one link carries both directions: the phone that was connected TO also sends, as notifications on
     *  NOTIFY (same frames), and the connecting phone confirms each packet it accepted by writing its id (UTF-8 hex) to
     *  ACK. A phone without them keeps working as before (two one-way links). */
    static final UUID NOTIFY = UUID.fromString("65D68A2D-F65A-4A18-AC79-D9DC654AE112");
    static final UUID ACK = UUID.fromString("65D68A2D-F65A-4A18-AC79-D9DC654AE113");
    static final UUID CCCD = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb");
    static final int LIMIT = 1024 * 1024, PIECE = 512, MAX_LINKS = 2, MAX_STREAMS = 4;
    /** iOS 54/250 (owner: reconnect in about 5 s): connect attempt abandoned after 8 s, a stalled write dropped after
     *  5 s, retry backoff capped at 5 s, rescan every 5 s with no link, maintenance every 2.5 s. */
    static final long CONNECT_GIVE_UP_MS = 8_000, STALLED_WRITE_MS = 5_000, BACKOFF_CAP_MS = 5_000, RESCAN_MS = 5_000, TICK_MS = 2_500;
    /** Owner, 5 Dec ("find a permanent solution to the Bluetooth disconnect"): a connection can stay open at the radio
     *  level while the other phone's app no longer answers (half-open), so one phone shows "connected" and nothing
     *  moves. A quiet link is checked every LINK_CHECK_MS by writing "ping" to the other phone's acknowledgement
     *  characteristic; its app answers every write there (iOS 55+ and Android). No answer in LINK_ANSWER_MS: the link
     *  is dropped and found again within seconds. Any answered write or arriving packet counts as hearing it. */
    static final long LINK_CHECK_MS = 10_000, LINK_ANSWER_MS = 5_000;
    static final byte[] PING = "ping".getBytes(StandardCharsets.UTF_8);
    static boolean linkCheckDue(long lastHeardMs, long pingSentMs, long nowMs) { return pingSentMs == 0 && nowMs - lastHeardMs >= LINK_CHECK_MS; }
    static boolean linkDead(long pingSentMs, long nowMs) { return pingSentMs > 0 && nowMs - pingSentMs > LINK_ANSWER_MS; }
    static long backoffMs(int failures) { return Math.min(BACKOFF_CAP_MS, (1L << Math.max(0, Math.min(6, failures))) * 1000L); }
    static final int ATT_UNLIKELY = 0x0E, ATT_INSUFFICIENT_RESOURCES = 0x11, ATT_INVALID_LENGTH = 0x0D;

    /** iOS NearbyFrameDecoder: 4-byte big-endian length, then the packet. At most 8 packets per feed. */
    static final class FrameDecoder {
        private byte[] buffer = new byte[0];
        private int expected = -1;
        List<byte[]> feed(byte[] chunk) throws Exception {
            if (chunk == null || chunk.length == 0 || chunk.length > PIECE || buffer.length + chunk.length > LIMIT + 516) throw new Exception("Invalid nearby fragment.");
            byte[] next = new byte[buffer.length + chunk.length];
            System.arraycopy(buffer, 0, next, 0, buffer.length); System.arraycopy(chunk, 0, next, buffer.length, chunk.length); buffer = next;
            List<byte[]> frames = new ArrayList<>();
            while (true) {
                if (expected < 0) {
                    if (buffer.length < 4) break;
                    long size = ((buffer[0] & 255L) << 24) | ((buffer[1] & 255L) << 16) | ((buffer[2] & 255L) << 8) | (buffer[3] & 255L);
                    if (size <= 0 || size > LIMIT) throw new Exception("Invalid nearby packet length.");
                    expected = (int) size; buffer = java.util.Arrays.copyOfRange(buffer, 4, buffer.length);
                }
                if (buffer.length < expected) break;
                frames.add(java.util.Arrays.copyOfRange(buffer, 0, expected));
                buffer = java.util.Arrays.copyOfRange(buffer, expected, buffer.length); expected = -1;
                if (frames.size() > 8) throw new Exception("Too many nearby packets.");
            }
            return frames;
        }
    }
    /** A long write from an iPhone (ATT Prepare Write pieces, then Execute Write). CoreBluetooth writes up to 512 bytes
     *  "with response" whatever the connection's MTU, so when a piece doesn't fit one ATT packet it arrives in order as
     *  prepared parts. They are joined here and then handled exactly like one write of the whole piece. */
    static final class PreparedWrite {
        private byte[] bytes = new byte[0];
        boolean confirmation; // a long write to ACK rather than PACKET
        boolean append(int offset, byte[] value) {
            if (value == null || offset != bytes.length || bytes.length + value.length > PIECE) return false;
            byte[] next = java.util.Arrays.copyOf(bytes, bytes.length + value.length);
            System.arraycopy(value, 0, next, bytes.length, value.length); bytes = next; return true;
        }
        byte[] bytes() { return bytes; }
    }
    static byte[] encode(byte[] packet) throws Exception {
        if (packet == null || packet.length == 0 || packet.length > LIMIT) throw new Exception("Nearby packet exceeds its limit.");
        byte[] out = new byte[packet.length + 4]; int n = packet.length;
        out[0] = (byte) (n >>> 24); out[1] = (byte) (n >>> 16); out[2] = (byte) (n >>> 8); out[3] = (byte) n;
        System.arraycopy(packet, 0, out, 4, n); return out;
    }

    /** Hands a checked envelope to the app; returns whether it was new (to carry it on) or throws if it failed its checks. */
    interface Inbox {
        boolean accept(JSONObject envelope) throws Exception;
        /** Whether the packet itself fails its checks (signature, form). False when the app was only busy or not ready. */
        boolean invalid(JSONObject envelope);
        /** Another phone acknowledged the whole packet (iOS 53/249: the message then shows as sent over Bluetooth). */
        void delivered(String id);
    }
    /** iOS 53/249: a packet a phone refused is offered to it again after 2 minutes instead of never. */
    static final long REFUSED_RETRY_MS = 2 * 60_000L;
    static boolean stillRefused(Long refusedAtMs, long nowMs) { return refusedAtMs != null && nowMs >= refusedAtMs && nowMs - refusedAtMs < REFUSED_RETRY_MS; }
    /** iOS 53/249: only a packet that fails its own checks is refused; anything else answers "try again". */
    static int refusalCode(boolean packetInvalid) { return packetInvalid ? ATT_UNLIKELY : ATT_INSUFFICIENT_RESOURCES; }
    /** The envelopes this phone may carry now (own outbox and carried packets), each with its "id". */
    interface Outbox { List<JSONObject> packets() throws Exception; }

    private final Context context;
    private final Inbox inbox;
    private final Outbox outbox;
    private final Runnable changed;
    private final ScheduledExecutorService worker = Executors.newSingleThreadScheduledExecutor();
    private BluetoothAdapter adapter;
    private BluetoothGattServer server;
    private BluetoothLeAdvertiser advertiser;
    private BluetoothLeScanner scanner;
    private volatile boolean running, advertising, scanning;
    private volatile String status = "Starting Bluetooth…";
    private final Set<String> seen = new HashSet<>();
    // Outgoing links (this phone connected to another and writes to it).
    private final Map<String, BluetoothGatt> connections = new HashMap<>();
    private final Map<String, BluetoothGattCharacteristic> writers = new HashMap<>();
    private final Map<String, Integer> pieceSize = new HashMap<>();
    private final Map<String, Long> retryAfter = new HashMap<>();
    private final Map<String, Integer> failures = new HashMap<>();
    private final Map<String, Set<String>> sent = new HashMap<>();
    private final Map<String, Map<String, Long>> refused = new HashMap<>();
    private static final class Transfer { String id; byte[] bytes; int offset, pending; long lastProgress = System.currentTimeMillis(); }
    private final Map<String, Transfer> transfers = new HashMap<>();
    // Incoming streams (another phone writes to this one).
    private final Map<String, FrameDecoder> streams = new HashMap<>();
    private final Map<String, Long> streamSeen = new HashMap<>();
    private final Set<String> validating = new HashSet<>();
    private final Map<String, PreparedWrite> preparing = new HashMap<>();
    // Both-ways link, connected-to side: who subscribed, their packet size, what's going out, and what they sent us.
    private BluetoothGattCharacteristic notifier;
    private final Map<String, BluetoothDevice> subscribers = new HashMap<>();
    private final Map<String, Integer> serverMtu = new HashMap<>();
    private final Map<String, Transfer> outTransfers = new HashMap<>();
    private final Map<String, Set<String>> outSent = new HashMap<>(), receivedFrom = new HashMap<>();
    // Both-ways link, connecting side: where to confirm, packets arriving by notification, and confirmations to write.
    private final Map<String, BluetoothGattCharacteristic> ackWriters = new HashMap<>();
    private final Map<String, FrameDecoder> inbound = new HashMap<>();
    private final Map<String, ArrayDeque<byte[]>> inboundQueue = new HashMap<>();
    private final Set<String> inboundBusy = new HashSet<>(), subscribing = new HashSet<>(), ackInFlight = new HashSet<>();
    private final Map<String, ArrayDeque<String>> pendingAcks = new HashMap<>();
    private final Map<String, Long> lastHeard = new HashMap<>(), pingSent = new HashMap<>();
    private void heard(String address) { lastHeard.put(address, System.currentTimeMillis()); pingSent.remove(address); }
    private volatile boolean serviceReady;
    // The carry queue, refreshed from the app every few seconds and on every new outgoing packet.
    private final LinkedHashMap<String, byte[]> queue = new LinkedHashMap<>();
    private long lastRescan, ticks;
    private int received, written;

    NearbyBle(Context context, Inbox inbox, Outbox outbox, Runnable changed) { this.context = context.getApplicationContext(); this.inbox = inbox; this.outbox = outbox; this.changed = changed; }

    void start() {
        worker.execute(() -> {
            try {
                if (!context.getPackageManager().hasSystemFeature(android.content.pm.PackageManager.FEATURE_BLUETOOTH_LE)) { status = "This phone has no Bluetooth LE, so iPhones can't connect."; return; }
                BluetoothManager manager = context.getSystemService(BluetoothManager.class);
                adapter = manager == null ? null : manager.getAdapter();
                if (adapter == null || !adapter.isEnabled()) { status = "Bluetooth is off."; return; }
                running = true;
                server = manager.openGattServer(context, serverCallback);
                if (server != null) {
                    BluetoothGattService service = new BluetoothGattService(SERVICE, BluetoothGattService.SERVICE_TYPE_PRIMARY);
                    service.addCharacteristic(new BluetoothGattCharacteristic(PACKET, BluetoothGattCharacteristic.PROPERTY_WRITE, BluetoothGattCharacteristic.PERMISSION_WRITE));
                    notifier = new BluetoothGattCharacteristic(NOTIFY, BluetoothGattCharacteristic.PROPERTY_NOTIFY, BluetoothGattCharacteristic.PERMISSION_READ);
                    notifier.addDescriptor(new android.bluetooth.BluetoothGattDescriptor(CCCD, android.bluetooth.BluetoothGattDescriptor.PERMISSION_READ | android.bluetooth.BluetoothGattDescriptor.PERMISSION_WRITE));
                    service.addCharacteristic(notifier);
                    service.addCharacteristic(new BluetoothGattCharacteristic(ACK, BluetoothGattCharacteristic.PROPERTY_WRITE, BluetoothGattCharacteristic.PERMISSION_WRITE));
                    // Advertising starts once the service is registered (onServiceAdded), so a phone that connects
                    // always finds it.
                    if (!server.addService(service)) status = "Couldn't register the nearby service.";
                } else status = "This phone can't accept Bluetooth LE connections; it can still connect to others.";
                rescan();
                worker.scheduleWithFixedDelay(this::maintenance, TICK_MS, TICK_MS, TimeUnit.MILLISECONDS);
            } catch (Throwable unavailable) { status = "Bluetooth LE couldn't start: " + unavailable.getMessage(); }
            changed.run();
        });
    }
    void stop() {
        worker.execute(() -> {
            running = false;
            try { if (advertiser != null) advertiser.stopAdvertising(advertise); } catch (Throwable ignored) { }
            try { if (scanner != null) scanner.stopScan(scan); } catch (Throwable ignored) { }
            for (BluetoothGatt gatt : connections.values()) try { gatt.disconnect(); gatt.close(); } catch (Throwable ignored) { }
            try { if (server != null) server.close(); } catch (Throwable ignored) { }
            connections.clear(); writers.clear(); transfers.clear(); streams.clear(); preparing.clear(); queue.clear(); serviceReady = false;
            subscribers.clear(); serverMtu.clear(); outTransfers.clear(); outSent.clear(); receivedFrom.clear();
            ackWriters.clear(); inbound.clear(); inboundQueue.clear(); inboundBusy.clear(); subscribing.clear(); ackInFlight.clear(); pendingAcks.clear();
        });
        worker.shutdown();
    }

    /** A new outgoing or carried envelope: offer it to iPhones right away (iOS #54: requests too). */
    void offer(JSONObject envelope) {
        if (!running) return;
        worker.execute(() -> { try { put(envelope); pumpAll(); } catch (Exception ignored) { } });
    }
    private void put(JSONObject envelope) throws Exception {
        String id = envelope.optString("id"); if (!id.matches("[0-9a-f]{64}") || queue.containsKey(id)) return;
        byte[] bytes = envelope.toString().getBytes(StandardCharsets.UTF_8); if (bytes.length > LIMIT) return;
        queue.put(id, bytes);
        while (queue.size() > 128) queue.remove(queue.keySet().iterator().next());
    }

    JSONObject snapshot() throws Exception {
        Set<String> linked = new HashSet<>(writers.keySet()); linked.addAll(subscribers.keySet());
        return new JSONObject().put("links", linked.size()).put("incoming", streams.size()).put("advertising", advertising).put("scanning", scanning)
            .put("phones_seen", seen.size()).put("received", received).put("written", written).put("status", status)
            .put("diagnostic", (adapter != null && adapter.isEnabled() ? "Bluetooth on" : "Bluetooth off") + (advertising ? " · visible to nearby phones" : " · not visible yet") + " · phones seen: " + seen.size());
    }

    // ---- Advertising and scanning ----
    private final AdvertiseCallback advertise = new AdvertiseCallback() {
        @Override public void onStartSuccess(AdvertiseSettings settings) { advertising = true; changed.run(); }
        @Override public void onStartFailure(int errorCode) { advertising = errorCode == ADVERTISE_FAILED_ALREADY_STARTED; if (!advertising) status = "Couldn't become visible to nearby phones (" + errorCode + ")."; changed.run(); }
    };
    private void advertise() {
        try {
            advertiser = adapter.getBluetoothLeAdvertiser(); if (advertiser == null) { status = "This phone can't advertise over Bluetooth LE."; return; }
            AdvertiseSettings settings = new AdvertiseSettings.Builder().setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_BALANCED).setConnectable(true).setTimeout(0).setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_MEDIUM).build();
            AdvertiseData data = new AdvertiseData.Builder().addServiceUuid(new ParcelUuid(SERVICE)).setIncludeDeviceName(false).build();
            advertiser.startAdvertising(settings, data, advertise);
        } catch (Throwable unavailable) { advertising = false; }
    }
    private final ScanCallback scan = new ScanCallback() {
        @Override public void onScanResult(int type, ScanResult result) { BluetoothDevice device = result.getDevice(); if (device != null) worker.execute(() -> found(device)); }
        @Override public void onBatchScanResults(List<ScanResult> results) { for (ScanResult r : results) onScanResult(0, r); }
        @Override public void onScanFailed(int errorCode) { scanning = false; status = "Bluetooth scan failed (" + errorCode + ")."; changed.run(); }
    };
    private void rescan() {
        try {
            scanner = adapter.getBluetoothLeScanner(); if (scanner == null) return;
            try { scanner.stopScan(scan); } catch (Throwable ignored) { }
            List<ScanFilter> filters = new ArrayList<>(); filters.add(new ScanFilter.Builder().setServiceUuid(new ParcelUuid(SERVICE)).build());
            scanner.startScan(filters, new ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), scan);
            scanning = true; lastRescan = System.currentTimeMillis();
            if (writers.isEmpty()) status = "Searching for nearby phones…";
        } catch (Throwable unavailable) { scanning = false; }
    }
    private void found(BluetoothDevice device) {
        String address = device.getAddress();
        if (seen.size() > 256) seen.clear(); // iPhones change their Bluetooth address every few minutes
        if (seen.add(address)) changed.run();
        if (!running || connections.size() >= MAX_LINKS || connections.containsKey(address) || retryAfter.getOrDefault(address, 0L) > System.currentTimeMillis()) return;
        BluetoothGatt gatt = device.connectGatt(context, false, client, BluetoothDevice.TRANSPORT_LE);
        if (gatt == null) return;
        connections.put(address, gatt);
        // iOS 49/245 #51 and 54/250: a connection that isn't a working link in 8 s is dropped and its slot freed.
        worker.schedule(() -> { if (!writers.containsKey(address) && connections.get(address) == gatt) drop(address, gatt); }, CONNECT_GIVE_UP_MS, TimeUnit.MILLISECONDS);
    }

    // ---- Writing to another phone ----
    private final BluetoothGattCallback client = new BluetoothGattCallback() {
        @Override public void onConnectionStateChange(BluetoothGatt gatt, int status, int state) {
            worker.execute(() -> {
                String address = gatt.getDevice().getAddress();
                if (state == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) { try { if (!gatt.requestMtu(517)) gatt.discoverServices(); } catch (Throwable broken) { drop(address, gatt); } }
                else drop(address, gatt);
            });
        }
        @Override public void onMtuChanged(BluetoothGatt gatt, int mtu, int status) {
            worker.execute(() -> { pieceSize.put(gatt.getDevice().getAddress(), Math.max(20, Math.min(PIECE, mtu - 3))); try { gatt.discoverServices(); } catch (Throwable broken) { drop(gatt.getDevice().getAddress(), gatt); } });
        }
        @Override public void onServicesDiscovered(BluetoothGatt gatt, int status) {
            worker.execute(() -> {
                String address = gatt.getDevice().getAddress();
                BluetoothGattService service = status == BluetoothGatt.GATT_SUCCESS ? gatt.getService(SERVICE) : null;
                BluetoothGattCharacteristic value = service == null ? null : service.getCharacteristic(PACKET);
                if (value == null || (value.getProperties() & BluetoothGattCharacteristic.PROPERTY_WRITE) == 0) { drop(address, gatt); return; }
                writers.put(address, value); retryAfter.remove(address); failures.remove(address);
                NearbyBle.this.status = "Nearby phone connected"; changed.run();
                // iOS 55/251: also listen on this connection, so the other phone can send without a link of its own.
                BluetoothGattCharacteristic out = service.getCharacteristic(NOTIFY), ack = service.getCharacteristic(ACK);
                android.bluetooth.BluetoothGattDescriptor config = out == null ? null : out.getDescriptor(CCCD);
                if (out != null && ack != null && config != null && (out.getProperties() & BluetoothGattCharacteristic.PROPERTY_NOTIFY) != 0) {
                    ackWriters.put(address, ack); inbound.put(address, new FrameDecoder()); inboundQueue.put(address, new ArrayDeque<>());
                    try {
                        if (gatt.setCharacteristicNotification(out, true) && writeDescriptor(gatt, config, android.bluetooth.BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)) {
                            subscribing.add(address);
                            worker.schedule(() -> { if (subscribing.remove(address)) pump(address); }, 3, TimeUnit.SECONDS); // never wait on a lost answer
                            return;
                        }
                    } catch (Throwable notNow) { }
                }
                pump(address);
            });
        }
        /** iOS 53/249: the other phone restarted Bluetooth and added its service again; find it again on the same link. */
        @Override public void onServiceChanged(BluetoothGatt gatt) {
            worker.execute(() -> {
                String address = gatt.getDevice().getAddress();
                if (connections.get(address) != gatt) return;
                writers.remove(address); transfers.remove(address); sent.remove(address); forgetInbound(address);
                try { if (!gatt.discoverServices()) drop(address, gatt); } catch (Throwable broken) { drop(address, gatt); }
                changed.run();
            });
        }
        @Override public void onCharacteristicWrite(BluetoothGatt gatt, BluetoothGattCharacteristic characteristic, int code) {
            final boolean confirmation = characteristic != null && ACK.equals(characteristic.getUuid());
            worker.execute(() -> {
                String address = gatt.getDevice().getAddress();
                if (confirmation) { ackInFlight.remove(address); if (code == BluetoothGatt.GATT_SUCCESS) heard(address); pump(address); return; }
                written(address, code);
            });
        }
        @Override public void onDescriptorWrite(BluetoothGatt gatt, android.bluetooth.BluetoothGattDescriptor descriptor, int code) {
            worker.execute(() -> { String address = gatt.getDevice().getAddress(); subscribing.remove(address); pump(address); });
        }
        /** Android 13+: a piece of a packet the other phone sent as a notification. */
        @Override public void onCharacteristicChanged(BluetoothGatt gatt, BluetoothGattCharacteristic characteristic, byte[] value) {
            if (!NOTIFY.equals(characteristic.getUuid()) || value == null) return;
            final byte[] piece = value.clone();
            worker.execute(() -> arrived(gatt, piece));
        }
        @SuppressWarnings("deprecation")
        @Override public void onCharacteristicChanged(BluetoothGatt gatt, BluetoothGattCharacteristic characteristic) {
            if (android.os.Build.VERSION.SDK_INT >= 33 || !NOTIFY.equals(characteristic.getUuid())) return;
            byte[] value = characteristic.getValue(); if (value == null) return;
            final byte[] piece = value.clone();
            worker.execute(() -> arrived(gatt, piece));
        }
    };
    // ---- Both-ways link, connecting side: packets the other phone notifies over this phone's connection ----
    /** Writes "ping" to a quiet link (see LINK_CHECK_MS). Only between other requests: Android runs one GATT request at a time. */
    private void checkLink(String address, long now) {
        BluetoothGatt gatt = connections.get(address); BluetoothGattCharacteristic ack = ackWriters.get(address);
        if (gatt == null || ack == null || subscribing.contains(address)) return;
        if (linkDead(pingSent.getOrDefault(address, 0L), now)) { status = "A nearby phone stopped answering; reconnecting."; drop(address, gatt); return; }
        Transfer transfer = transfers.get(address);
        if (ackInFlight.contains(address) || transfer != null && transfer.pending > 0) return;
        if (!linkCheckDue(lastHeard.getOrDefault(address, now), pingSent.getOrDefault(address, 0L), now)) { lastHeard.putIfAbsent(address, now); return; }
        boolean started; try { started = write(gatt, ack, PING); } catch (Throwable broken) { started = false; }
        if (started) { ackInFlight.add(address); pingSent.put(address, now); }
    }
    private void forgetInbound(String address) {
        ackWriters.remove(address); inbound.remove(address); inboundQueue.remove(address); inboundBusy.remove(address);
        subscribing.remove(address); ackInFlight.remove(address); pendingAcks.remove(address); lastHeard.remove(address); pingSent.remove(address);
    }
    private void arrived(BluetoothGatt gatt, byte[] piece) {
        String address = gatt.getDevice().getAddress();
        if (!running || connections.get(address) != gatt || piece.length == 0) return;
        heard(address);
        try {
            FrameDecoder decoder = inbound.computeIfAbsent(address, k -> new FrameDecoder());
            List<byte[]> frames = decoder.feed(piece);
            if (frames.isEmpty()) return;
            ArrayDeque<byte[]> waiting = inboundQueue.computeIfAbsent(address, k -> new ArrayDeque<>());
            waiting.addAll(frames);
            if (waiting.size() > 32) throw new Exception("Too many nearby packets waiting.");
            drainInbound(address);
        } catch (Exception broken) {
            // A broken stream can't be repaired in place: drop the link, which reconnects within seconds and starts clean.
            status = "Nearby stream interrupted; reconnecting."; drop(address, gatt);
        }
    }
    /** Checks and saves arrived packets one at a time, and confirms each accepted one to the phone that sent it. */
    private void drainInbound(String address) {
        ArrayDeque<byte[]> waiting = inboundQueue.get(address);
        if (!running || inboundBusy.contains(address) || waiting == null || waiting.isEmpty()) return;
        byte[] frame = waiting.poll(); inboundBusy.add(address);
        new Thread(() -> {
            String confirmed = null; boolean fresh = false; JSONObject envelope = null;
            try {
                envelope = new JSONObject(new String(frame, StandardCharsets.UTF_8));
                fresh = inbox.accept(envelope);
                confirmed = envelope.optString("id"); // new, or already kept: either way this phone has it
            } catch (Throwable rejected) { status = "Packet rejected: " + rejected.getMessage(); }
            final String id = confirmed; final boolean carry = fresh; final JSONObject accepted = envelope;
            worker.execute(() -> {
                inboundBusy.remove(address);
                if (id != null && id.matches("[0-9a-f]{64}")) {
                    received++;
                    sent.computeIfAbsent(address, k -> new HashSet<>()).add(id); // never written back to the phone it came from
                    ArrayDeque<String> acks = pendingAcks.computeIfAbsent(address, k -> new ArrayDeque<>());
                    if (acks.size() < 64) acks.add(id);
                    if (carry && accepted != null) try { put(accepted); } catch (Exception ignored) { }
                }
                pumpAll(); changed.run(); drainInbound(address);
            });
        }, "nearby-ble-inbound").start();
    }
    /** Writes one waiting confirmation. Android runs one GATT request at a time, so this goes between packet pieces. */
    private boolean sendAck(String address, BluetoothGatt gatt) {
        ArrayDeque<String> acks = pendingAcks.get(address); BluetoothGattCharacteristic ack = ackWriters.get(address);
        if (acks == null || acks.isEmpty() || ack == null || ackInFlight.contains(address)) return false;
        String id = acks.peek();
        boolean started; try { started = write(gatt, ack, id.getBytes(StandardCharsets.UTF_8)); } catch (Throwable broken) { started = false; }
        if (started) { acks.poll(); ackInFlight.add(address); return true; }
        worker.schedule(() -> pump(address), 500, TimeUnit.MILLISECONDS); return true;
    }
    @SuppressWarnings("deprecation")
    private static boolean writeDescriptor(BluetoothGatt gatt, android.bluetooth.BluetoothGattDescriptor descriptor, byte[] value) {
        if (android.os.Build.VERSION.SDK_INT >= 33) return gatt.writeDescriptor(descriptor, value) == android.bluetooth.BluetoothStatusCodes.SUCCESS;
        descriptor.setValue(value); return gatt.writeDescriptor(descriptor);
    }
    private void drop(String address, BluetoothGatt gatt) {
        boolean known = connections.remove(address) != null | writers.remove(address) != null;
        transfers.remove(address); sent.remove(address); pieceSize.remove(address); forgetInbound(address);
        try { gatt.disconnect(); } catch (Throwable ignored) { } try { gatt.close(); } catch (Throwable ignored) { }
        if (!known || !running) { changed.run(); return; }
        // Bounded backoff before trying that phone again; the packets stay queued.
        int count = Math.min(6, failures.getOrDefault(address, 0) + 1); failures.put(address, count);
        if (failures.size() > 32) { failures.clear(); retryAfter.clear(); }
        retryAfter.put(address, System.currentTimeMillis() + backoffMs(count));
        status = "Link ended. Reconnecting when nearby; saved packets are kept.";
        changed.run();
    }
    private void pumpAll() {
        for (String address : new ArrayList<>(writers.keySet())) pump(address);
        for (String address : new ArrayList<>(subscribers.keySet())) pumpOut(address);
    }
    private void pump(String address) {
        BluetoothGatt gatt = connections.get(address); BluetoothGattCharacteristic value = writers.get(address);
        if (!running || gatt == null || value == null || subscribing.contains(address) || ackInFlight.contains(address)) return;
        Transfer transfer = transfers.get(address);
        // A confirmation goes first whenever no packet piece is waiting for its answer.
        if ((transfer == null || transfer.pending == 0) && sendAck(address, gatt)) return;
        if (transfer == null) {
            Set<String> done = sent.getOrDefault(address, new HashSet<>()); Map<String, Long> skip = refused.getOrDefault(address, new HashMap<>());
            long now = System.currentTimeMillis();
            for (Map.Entry<String, byte[]> entry : queue.entrySet()) {
                if (done.contains(entry.getKey()) || stillRefused(skip.get(entry.getKey()), now)) continue;
                try { transfer = new Transfer(); transfer.id = entry.getKey(); transfer.bytes = encode(entry.getValue()); transfers.put(address, transfer); } catch (Exception skipIt) { continue; }
                break;
            }
            if (transfer == null) return;
        }
        if (transfer.pending > 0) return;
        int length = Math.min(pieceSize.getOrDefault(address, 20), transfer.bytes.length - transfer.offset);
        if (length <= 0) return;
        transfer.pending = length; transfer.lastProgress = System.currentTimeMillis();
        boolean started; try { started = write(gatt, value, java.util.Arrays.copyOfRange(transfer.bytes, transfer.offset, transfer.offset + length)); } catch (Throwable broken) { started = false; }
        if (!started) { transfer.pending = 0; worker.schedule(() -> pump(address), 500, TimeUnit.MILLISECONDS); }
    }
    /** One acknowledged write. Android 13+ takes the bytes with the call; older versions set them on the characteristic. */
    @SuppressWarnings("deprecation")
    private static boolean write(BluetoothGatt gatt, BluetoothGattCharacteristic value, byte[] piece) {
        if (android.os.Build.VERSION.SDK_INT >= 33)
            return gatt.writeCharacteristic(value, piece, BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT) == android.bluetooth.BluetoothStatusCodes.SUCCESS;
        value.setWriteType(BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT);
        value.setValue(piece);
        return gatt.writeCharacteristic(value);
    }
    private void written(String address, int code) {
        Transfer transfer = transfers.get(address); BluetoothGatt gatt = connections.get(address);
        if (transfer == null || gatt == null) return;
        if (code == BluetoothGatt.GATT_SUCCESS || code == ATT_INSUFFICIENT_RESOURCES || code == ATT_UNLIKELY) heard(address); // its app answered
        if (code == ATT_INSUFFICIENT_RESOURCES) { transfer.pending = 0; worker.schedule(() -> pump(address), 500, TimeUnit.MILLISECONDS); return; } // busy: same piece again
        if (code != BluetoothGatt.GATT_SUCCESS) {
            // A refusal on the final piece means the phone rejected this packet: skip it for that phone.
            if (transfer.offset + transfer.pending == transfer.bytes.length && code == ATT_UNLIKELY) {
                Map<String, Long> set = refused.computeIfAbsent(address, k -> new HashMap<>()); if (set.size() >= 256) set.clear(); set.put(transfer.id, System.currentTimeMillis());
                // iOS 53/249: the link itself is fine; skip this packet for now and keep sending the rest.
                transfers.remove(address); pump(address); return;
            }
            status = "Nearby write interrupted; retrying after reconnecting."; drop(address, gatt); return;
        }
        transfer.offset += transfer.pending; transfer.pending = 0; transfer.lastProgress = System.currentTimeMillis();
        if (transfer.offset == transfer.bytes.length) {
            sent.computeIfAbsent(address, k -> new HashSet<>()).add(transfer.id); transfers.remove(address); written++;
            try { inbox.delivered(transfer.id); } catch (Throwable ignored) { }
            changed.run();
        }
        pump(address);
    }

    // ---- Receiving from another phone ----
    private final BluetoothGattServerCallback serverCallback = new BluetoothGattServerCallback() {
        @Override public void onCharacteristicWriteRequest(BluetoothDevice device, int requestId, BluetoothGattCharacteristic characteristic, boolean preparedWrite, boolean responseNeeded, int offset, byte[] value) {
            worker.execute(() -> {
                if (characteristic != null && ACK.equals(characteristic.getUuid()) && !preparedWrite) { confirmed(device, requestId, offset, value, responseNeeded); return; }
                if (preparedWrite) prepare(device, requestId, characteristic, offset, value); else receive(device, requestId, characteristic, offset, value);
            });
        }
        @Override public void onExecuteWrite(BluetoothDevice device, int requestId, boolean execute) {
            worker.execute(() -> executePrepared(device, requestId, execute));
        }
        @Override public void onServiceAdded(int code, BluetoothGattService service) {
            worker.execute(() -> {
                if (service == null || !SERVICE.equals(service.getUuid())) return;
                serviceReady = code == BluetoothGatt.GATT_SUCCESS;
                if (serviceReady) advertise(); else status = "Couldn't register the nearby service (" + code + ").";
                changed.run();
            });
        }
        @Override public void onConnectionStateChange(BluetoothDevice device, int status, int state) {
            if (state == BluetoothProfile.STATE_DISCONNECTED) worker.execute(() -> {
                String address = device.getAddress();
                streams.remove(address); streamSeen.remove(address); validating.remove(address); preparing.remove(address);
                subscribers.remove(address); serverMtu.remove(address); outTransfers.remove(address); outSent.remove(address); receivedFrom.remove(address);
                changed.run();
            });
        }
        @Override public void onMtuChanged(BluetoothDevice device, int mtu) { worker.execute(() -> serverMtu.put(device.getAddress(), mtu)); }
        /** iOS 55/251: a phone that connected to this one subscribes to NOTIFY, so this phone can send to it too. */
        @Override public void onDescriptorWriteRequest(BluetoothDevice device, int requestId, android.bluetooth.BluetoothGattDescriptor descriptor, boolean preparedWrite, boolean responseNeeded, int offset, byte[] value) {
            worker.execute(() -> {
                String address = device.getAddress();
                boolean ours = descriptor != null && CCCD.equals(descriptor.getUuid()) && descriptor.getCharacteristic() != null && NOTIFY.equals(descriptor.getCharacteristic().getUuid());
                if (ours && value != null && value.length >= 1) {
                    if ((value[0] & 1) != 0) { subscribers.put(address, device); outSent.putIfAbsent(address, new HashSet<>()); outTransfers.remove(address); status = "Nearby phone connected"; }
                    else { subscribers.remove(address); outTransfers.remove(address); outSent.remove(address); }
                    changed.run();
                }
                if (responseNeeded) try { server.sendResponse(device, requestId, ours ? BluetoothGatt.GATT_SUCCESS : ATT_UNLIKELY, offset, value); } catch (Throwable ignored) { }
                if (ours) pumpOut(address);
            });
        }
        @Override public void onDescriptorReadRequest(BluetoothDevice device, int requestId, int offset, android.bluetooth.BluetoothGattDescriptor descriptor) {
            byte[] value = subscribers.containsKey(device.getAddress()) ? android.bluetooth.BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE : android.bluetooth.BluetoothGattDescriptor.DISABLE_NOTIFICATION_VALUE;
            try { server.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, 0, value); } catch (Throwable ignored) { }
        }
        @Override public void onNotificationSent(BluetoothDevice device, int code) { worker.execute(() -> notified(device.getAddress(), code)); }
    };
    /** A prepared part is checked (this service, in order, at most 512 bytes in all) and echoed back as ATT requires. */
    private void prepare(BluetoothDevice device, int requestId, BluetoothGattCharacteristic characteristic, int offset, byte[] value) {
        String address = device.getAddress();
        if (!running || characteristic == null || !PACKET.equals(characteristic.getUuid()) && !ACK.equals(characteristic.getUuid())) { preparing.remove(address); respond(device, requestId, ATT_UNLIKELY); return; }
        if (offset == 0) { PreparedWrite fresh = new PreparedWrite(); fresh.confirmation = ACK.equals(characteristic.getUuid()); preparing.put(address, fresh); }
        PreparedWrite parts = preparing.get(address);
        if (parts == null || !parts.append(offset, value)) { preparing.remove(address); respond(device, requestId, ATT_INVALID_LENGTH); return; }
        try { server.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, value); } catch (Throwable ignored) { }
    }
    private void executePrepared(BluetoothDevice device, int requestId, boolean execute) {
        PreparedWrite parts = preparing.remove(device.getAddress());
        if (!execute || parts == null || parts.bytes().length == 0) { respond(device, requestId, BluetoothGatt.GATT_SUCCESS); return; }
        if (parts.confirmation) { confirmed(device, requestId, 0, parts.bytes(), true); return; }
        handle(device, requestId, parts.bytes());
    }
    /** The other phone confirmed a packet this phone notified: it now counts as delivered ("Sent" in chat). */
    private void confirmed(BluetoothDevice device, int requestId, int offset, byte[] value, boolean responseNeeded) {
        if (running && offset == 0 && value != null && value.length > 0 && value.length <= 128) {
            String id = new String(value, StandardCharsets.UTF_8);
            if (queue.containsKey(id)) { written++; try { inbox.delivered(id); } catch (Throwable ignored) { } changed.run(); }
        }
        if (responseNeeded) respond(device, requestId, BluetoothGatt.GATT_SUCCESS);
    }
    /** Sends queued packets, one piece per notification, to a phone that connected to this one and subscribed. */
    private void pumpOut(String address) {
        BluetoothDevice device = subscribers.get(address);
        if (!running || device == null || notifier == null || server == null) return;
        Transfer transfer = outTransfers.get(address);
        if (transfer == null) {
            Set<String> done = outSent.computeIfAbsent(address, k -> new HashSet<>()), theirs = receivedFrom.getOrDefault(address, new HashSet<>());
            for (Map.Entry<String, byte[]> entry : queue.entrySet()) {
                if (done.contains(entry.getKey()) || theirs.contains(entry.getKey())) continue;
                try { transfer = new Transfer(); transfer.id = entry.getKey(); transfer.bytes = encode(entry.getValue()); outTransfers.put(address, transfer); } catch (Exception skipIt) { continue; }
                break;
            }
            if (transfer == null) return;
        }
        if (transfer.pending > 0) return;
        int length = Math.min(Math.min(PIECE, Math.max(20, serverMtu.getOrDefault(address, 23) - 3)), transfer.bytes.length - transfer.offset);
        if (length <= 0) { outTransfers.remove(address); return; }
        transfer.pending = length; transfer.lastProgress = System.currentTimeMillis();
        boolean started; try { started = notify(device, java.util.Arrays.copyOfRange(transfer.bytes, transfer.offset, transfer.offset + length)); } catch (Throwable broken) { started = false; }
        if (!started) { transfer.pending = 0; worker.schedule(() -> pumpOut(address), 200, TimeUnit.MILLISECONDS); }
    }
    @SuppressWarnings("deprecation")
    private boolean notify(BluetoothDevice device, byte[] piece) {
        if (android.os.Build.VERSION.SDK_INT >= 33) return server.notifyCharacteristicChanged(device, notifier, false, piece) == android.bluetooth.BluetoothStatusCodes.SUCCESS;
        notifier.setValue(piece); return server.notifyCharacteristicChanged(device, notifier, false);
    }
    private void notified(String address, int code) {
        Transfer transfer = outTransfers.get(address); if (transfer == null) return;
        if (code != BluetoothGatt.GATT_SUCCESS) { outTransfers.remove(address); worker.schedule(() -> pumpOut(address), 500, TimeUnit.MILLISECONDS); return; } // start that packet again
        transfer.offset += transfer.pending; transfer.pending = 0; transfer.lastProgress = System.currentTimeMillis();
        if (transfer.offset >= transfer.bytes.length) { outSent.computeIfAbsent(address, k -> new HashSet<>()).add(transfer.id); outTransfers.remove(address); }
        pumpOut(address);
    }
    private void respond(BluetoothDevice device, int requestId, int code) { try { server.sendResponse(device, requestId, code, 0, null); } catch (Throwable ignored) { } }
    private void receive(BluetoothDevice device, int requestId, BluetoothGattCharacteristic characteristic, int offset, byte[] value) {
        if (offset != 0 || characteristic == null || !PACKET.equals(characteristic.getUuid())) { respond(device, requestId, ATT_UNLIKELY); return; }
        handle(device, requestId, value);
    }
    /** One whole piece (a single write, or the joined parts of a long write), answered as iOS answers it. */
    private void handle(BluetoothDevice device, int requestId, byte[] value) {
        String address = device.getAddress();
        // One packet is checked at a time per phone; "busy" is retried by the sender, never remembered as a refusal.
        if (validating.contains(address)) { respond(device, requestId, ATT_INSUFFICIENT_RESOURCES); return; }
        if (!running || value == null || value.length > PIECE) { respond(device, requestId, ATT_UNLIKELY); return; }
        if (!streams.containsKey(address) && streams.size() >= MAX_STREAMS) { respond(device, requestId, ATT_INSUFFICIENT_RESOURCES); return; }
        List<byte[]> frames;
        FrameDecoder decoder = streams.computeIfAbsent(address, k -> new FrameDecoder());
        try { frames = decoder.feed(value); if (frames.size() > 1) throw new Exception("One packet at a time is required."); }
        catch (Exception bad) { streams.remove(address); respond(device, requestId, ATT_INVALID_LENGTH); return; }
        streamSeen.put(address, System.currentTimeMillis());
        if (frames.isEmpty()) { respond(device, requestId, BluetoothGatt.GATT_SUCCESS); return; }
        byte[] packet = frames.get(0);
        validating.add(address);
        // The app checks it like an envelope from the relay (signature, expiry, who it's for) before it's kept.
        new Thread(() -> {
            int code; boolean fresh = false; JSONObject envelope = null;
            try { envelope = new JSONObject(new String(packet, StandardCharsets.UTF_8)); }
            catch (Throwable notJson) { envelope = null; }
            if (envelope == null) code = ATT_UNLIKELY;
            else try { fresh = inbox.accept(envelope); code = BluetoothGatt.GATT_SUCCESS; }
            catch (Throwable rejected) {
                boolean invalid; try { invalid = inbox.invalid(envelope); } catch (Throwable unsure) { invalid = false; }
                code = refusalCode(invalid); status = invalid ? "Packet rejected: " + rejected.getMessage() : "Busy; the other phone will send it again.";
            }
            final int answer = code; final boolean carry = fresh; final JSONObject accepted = envelope;
            worker.execute(() -> {
                validating.remove(address); if (answer != BluetoothGatt.GATT_SUCCESS) streams.remove(address); else received++;
                if (accepted != null && answer == BluetoothGatt.GATT_SUCCESS) { Set<String> theirs = receivedFrom.computeIfAbsent(address, k -> new HashSet<>()); if (theirs.size() >= 512) theirs.clear(); theirs.add(accepted.optString("id")); }
                respond(device, requestId, answer);
                if (carry && accepted != null) try { put(accepted); pumpAll(); } catch (Exception ignored) { }
                changed.run();
            });
        }, "nearby-ble-check").start();
    }

    // ---- Every 5 seconds ----
    private void maintenance() {
        if (!running) return;
        long now = System.currentTimeMillis();
        for (Map.Entry<String, Long> e : new HashMap<>(streamSeen).entrySet()) if (now - e.getValue() > 30_000 && !validating.contains(e.getKey())) { streams.remove(e.getKey()); streamSeen.remove(e.getKey()); }
        for (Map.Entry<String, Transfer> e : new HashMap<>(transfers).entrySet()) if (now - e.getValue().lastProgress > STALLED_WRITE_MS && e.getValue().pending > 0) { BluetoothGatt gatt = connections.get(e.getKey()); if (gatt != null) drop(e.getKey(), gatt); }
        for (Map.Entry<String, Transfer> e : new HashMap<>(outTransfers).entrySet()) if (e.getValue().pending > 0 && now - e.getValue().lastProgress > STALLED_WRITE_MS) outTransfers.remove(e.getKey()); // start it again
        // iOS 49/245 #52: advertise whenever this phone isn't, so the other phone can always connect.
        if (!advertising && serviceReady) advertise();
        // iOS 46 #47 and 54/250: with no working link, scan afresh every 5 seconds so a nearby phone is found quickly.
        if (writers.isEmpty() && now - lastRescan >= RESCAN_MS) rescan();
        for (String address : new ArrayList<>(writers.keySet())) checkLink(address, now);
        if (++ticks % 2 != 0) { pumpAll(); return; } // the carry queue is refreshed from the app every 5 s
        try {
            List<JSONObject> packets = outbox.packets();
            Set<String> current = new HashSet<>();
            for (JSONObject envelope : packets) { put(envelope); current.add(envelope.optString("id")); }
            queue.keySet().retainAll(current);
        } catch (Exception notNow) { }
        pumpAll();
    }
}
