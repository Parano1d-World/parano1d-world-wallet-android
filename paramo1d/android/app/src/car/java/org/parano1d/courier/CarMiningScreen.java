package org.parano1d.courier;

import android.app.KeyguardManager;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import androidx.annotation.NonNull;
import androidx.car.app.CarContext;
import androidx.car.app.CarToast;
import androidx.car.app.Screen;
import androidx.car.app.constraints.ConstraintManager;
import androidx.car.app.model.Action;
import androidx.car.app.model.ActionStrip;
import androidx.car.app.model.CarColor;
import androidx.car.app.model.CarIcon;
import androidx.car.app.model.GridItem;
import androidx.car.app.model.GridTemplate;
import androidx.car.app.model.ItemList;
import androidx.car.app.model.MessageTemplate;
import androidx.car.app.model.Template;
import androidx.car.app.versioning.CarAppApiLevels;
import androidx.core.graphics.drawable.IconCompat;
import androidx.lifecycle.DefaultLifecycleObserver;
import androidx.lifecycle.Lifecycle;
import androidx.lifecycle.LifecycleOwner;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * The car's one screen: a grid of the paired computers (Mining / Idle / Offline, hashrate, hottest GPU), refreshed
 * every 20 seconds while it's shown. Tapping a tile opens a confirm screen for Stop or Start, only when that is
 * turned on in Settings → Voice & car; otherwise it says how to turn it on (on the phone, when parked).
 *
 * What the car never shows or does (Car app quality IT-1): pairing, renaming or reordering computers, power,
 * temperature limit, safety stop, CPU threads, payout, pool, addresses or amounts.
 *
 * The rig keys need the phone to be unlocked, so a locked phone shows "Unlock your phone" and nothing is sent.
 * Offline mode and App VPN keep the car screen off (requests would leave the tunnel, or go online at all).
 * With no computer paired, one labelled sample tile shows what the screen looks like; it sends nothing.
 */
final class CarMiningScreen extends Screen implements DefaultLifecycleObserver {
    private static final long REFRESH_MS = 20_000L;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Map<String, JSONObject> results = new ConcurrentHashMap<>();
    private volatile boolean checking;
    private volatile String busy = "";
    private final Runnable tick = this::refresh;

    CarMiningScreen(@NonNull CarContext context) {
        super(context);
        I18n.init(context);
        getLifecycle().addObserver(this);
    }

    @Override public void onStart(@NonNull LifecycleOwner owner) { refresh(); }
    @Override public void onStop(@NonNull LifecycleOwner owner) { main.removeCallbacks(tick); }
    @Override public void onDestroy(@NonNull LifecycleOwner owner) { main.removeCallbacks(tick); worker.shutdownNow(); }

    private Context app() { return getCarContext().getApplicationContext(); }
    private boolean shown() { return getLifecycle().getCurrentState().isAtLeast(Lifecycle.State.STARTED); }
    private boolean phoneLocked() {
        KeyguardManager keyguard = getCarContext().getSystemService(KeyguardManager.class);
        return keyguard != null && keyguard.isDeviceLocked();
    }
    private boolean blocked() { return MiningAlerts.backgroundBlocked(app()); }

    // ------------------------------------------------------------------ status

    private void refresh() {
        main.removeCallbacks(tick);
        if (!VoiceControls.carStatus(app()) || blocked() || Mining.list(app()).length() == 0) { invalidate(); return; }
        if (checking) return;
        checking = true;
        worker.execute(() -> {
            try {
                JSONArray rigs = Mining.list(app());
                for (int i = 0; i < rigs.length() && !Thread.currentThread().isInterrupted(); i++) {
                    JSONObject rig = rigs.optJSONObject(i); if (rig == null) continue;
                    results.put(rig.optString("id"), check(rig));
                }
            } finally {
                checking = false;
                main.post(() -> { if (!shown()) return; invalidate(); main.postDelayed(tick, REFRESH_MS); });
            }
        });
    }

    private JSONObject check(JSONObject rig) {
        JSONObject out = new JSONObject();
        try {
            if (phoneLocked()) return out.put("locked", true);
            try {
                JSONObject status = Mining.command(app(), rig.optString("id"), "status", null);
                out.put("status", status);
                MiningAlerts.observe(app(), rig, status);
            } catch (Mining.Failure failure) {
                if (failure.offline) MiningAlerts.observeOffline(app(), rig);
                if (failure.phoneControlOff()) out.put("phone_control_off", true);
                else if (failure.status == 401) out.put("revoked", true);
                else out.put("error", true);
            } catch (Exception keyUnavailable) {
                out.put(phoneLocked() ? "locked" : "error", true);
            }
        } catch (Exception ignored) { }
        return out;
    }

    static String hashrate(JSONObject telemetry) {
        if (telemetry == null) return null;
        String text = telemetry.optString("hashrateText", "").trim();
        if (text.matches("[0-9.,]+ ?[kKMGTP]H/s")) return text;
        double hs = telemetry.optDouble("hashrateHs", Double.NaN);
        if (Double.isNaN(hs) && text.matches("[0-9.,]+( ?H/s)?")) { try { hs = Double.parseDouble(text.replaceAll("[^0-9.]", "")); } catch (NumberFormatException ignored) { } }
        if (Double.isNaN(hs) || Double.isInfinite(hs) || hs < 0) return text.isEmpty() ? null : text;
        String[] units = { "H/s", "kH/s", "MH/s", "GH/s", "TH/s", "PH/s" };
        int i = 0; while (hs >= 1000 && i < units.length - 1) { hs /= 1000; i++; }
        return i == 0 ? Math.round(hs) + " " + units[i] : String.format(java.util.Locale.US, "%.2f %s", hs, units[i]);
    }
    static Integer hottest(JSONObject status) {
        JSONObject stats = status.optJSONObject("stats"); if (stats == null) return null;
        JSONArray gpus = stats.optJSONArray("gpus"); if (gpus == null) return null;
        Integer max = null;
        for (int i = 0; i < gpus.length() && i < 16; i++) {
            JSONObject gpu = gpus.optJSONObject(i); if (gpu == null) continue;
            double t = gpu.optDouble("tempC", Double.NaN);
            if (!Double.isNaN(t) && !Double.isInfinite(t) && (max == null || t > max)) max = (int) Math.round(t);
        }
        return max;
    }
    /** One line for the tile: what the rig reports, never an address, pool, payout or amount. */
    static String line(JSONObject result) {
        if (result == null) return null;
        if (result.optBoolean("locked")) return "Unlock your phone";
        if (result.optBoolean("phone_control_off")) return "Phone control off";
        if (result.optBoolean("revoked")) return "Not paired";
        if (result.optBoolean("error")) return "Offline";
        JSONObject status = result.optJSONObject("status"); if (status == null) return null;
        if (!status.optBoolean("running")) return "Idle";
        StringBuilder text = new StringBuilder("Mining");
        String rate = hashrate(status.optJSONObject("telemetry")); if (rate != null) text.append(" · ").append(rate);
        Integer hot = hottest(status); if (hot != null) text.append(" · ").append(hot).append(" °C");
        return text.toString();
    }
    private static boolean running(JSONObject result) {
        JSONObject status = result == null ? null : result.optJSONObject("status");
        return status != null && status.optBoolean("running");
    }

    // ------------------------------------------------------------------ template

    private CarIcon icon(int drawable, CarColor tint) {
        return new CarIcon.Builder(IconCompat.createWithResource(getCarContext(), drawable)).setTint(tint).build();
    }
    private int gridLimit() {
        try {
            if (getCarContext().getCarAppApiLevel() >= CarAppApiLevels.LEVEL_2)
                return getCarContext().getCarService(ConstraintManager.class).getContentLimit(ConstraintManager.CONTENT_LIMIT_TYPE_GRID);
        } catch (Exception ignored) { }
        return 6;
    }
    @SuppressWarnings("deprecation")
    private MessageTemplate message(String title, String text) {
        return new MessageTemplate.Builder(text).setTitle(I18n.t(title)).setHeaderAction(Action.APP_ICON).setIcon(icon(R.drawable.car_info, CarColor.DEFAULT)).build();
    }

    @SuppressWarnings("deprecation") // GridTemplate title/header/action strip: still supported by every car host
    @NonNull @Override public Template onGetTemplate() {
        Context context = app();
        JSONArray rigs = Mining.list(context);
        if (rigs.length() == 0) {
            ItemList sample = new ItemList.Builder().addItem(new GridItem.Builder().setTitle(I18n.t("Sample computer")).setText(I18n.t("Sample · Idle"))
                .setImage(icon(R.drawable.car_idle, CarColor.DEFAULT), GridItem.IMAGE_TYPE_ICON)
                .setOnClickListener(() -> toast("This is a sample. Pair your own computer in Parano1d on your phone when you're parked.")).build()).build();
            return new GridTemplate.Builder().setTitle(I18n.t("Mining · sample")).setHeaderAction(Action.APP_ICON).setSingleList(sample).build();
        }
        if (blocked()) return message("Mining", "Mining isn't shown in the car while Offline mode or App VPN is on in Parano1d.");
        if (!VoiceControls.carStatus(context))
            return message("Mining in the car is off", "Turn on Mining status in the car in Parano1d on your phone: Settings › Voice & car. Only use your phone when it's safe to do so.");

        ItemList.Builder list = new ItemList.Builder();
        boolean anyKnown = false;
        int limit = Math.max(1, gridLimit());
        for (int i = 0; i < rigs.length() && i < limit; i++) {
            JSONObject rig = rigs.optJSONObject(i); if (rig == null) continue;
            String id = rig.optString("id"), label = rig.optString("label", "Mining computer");
            JSONObject result = results.get(id);
            String text = id.equals(busy) ? "Sending…" : line(result);
            GridItem.Builder item = new GridItem.Builder().setTitle(label.isEmpty() ? I18n.t("Mining computer") : label);
            if (text == null) { item.setLoading(true); list.addItem(item.build()); continue; }
            anyKnown = true;
            int drawable; CarColor tint;
            if (result != null && result.optBoolean("locked")) { drawable = R.drawable.car_lock; tint = CarColor.DEFAULT; }
            else if (running(result)) { drawable = R.drawable.car_mining; tint = CarColor.GREEN; }
            else if (result != null && result.has("status")) { drawable = R.drawable.car_idle; tint = CarColor.DEFAULT; }
            else { drawable = R.drawable.car_offline; tint = CarColor.YELLOW; }
            list.addItem(item.setText(I18n.t(text)).setImage(icon(drawable, tint), GridItem.IMAGE_TYPE_ICON).setOnClickListener(() -> tap(rig)).build());
        }
        GridTemplate.Builder grid = new GridTemplate.Builder().setTitle(I18n.t("Mining")).setHeaderAction(Action.APP_ICON)
            .setActionStrip(new ActionStrip.Builder().addAction(new Action.Builder().setTitle(I18n.t("Refresh")).setOnClickListener(this::refresh).build()).build());
        if (!anyKnown && checking) return grid.setLoading(true).build();
        return grid.setSingleList(list.build()).build();
    }

    // ------------------------------------------------------------------ start / stop

    private void toast(String text) { main.post(() -> CarToast.makeText(getCarContext(), I18n.t(text), CarToast.LENGTH_LONG).show()); }

    private void tap(JSONObject rig) {
        String id = rig.optString("id"), name = rig.optString("label", "your computer");
        JSONObject result = results.get(id);
        if (!busy.isEmpty()) { toast("Still sending to " + name + "."); return; }
        if (phoneLocked() || result != null && result.optBoolean("locked")) { toast("Unlock your phone first."); return; }
        if (result != null && result.optBoolean("phone_control_off")) { toast("Phone control is off on " + name + "."); return; }
        if (result == null || !result.has("status")) { toast(name + " is offline. Nothing was sent."); return; }
        boolean stop = running(result);
        if (stop ? !VoiceControls.carCanStop(app()) : !VoiceControls.carCanStart(app())) {
            toast((stop ? "Stopping" : "Starting") + " from the car is off. Turn it on in Parano1d › Settings › Voice & car when you're parked.");
            return;
        }
        getScreenManager().push(new Confirm(getCarContext(), name, stop, () -> send(rig, stop ? "stop" : "start")));
    }

    private void send(JSONObject rig, String cmd) {
        String id = rig.optString("id"), name = rig.optString("label", "your computer");
        busy = id; invalidate();
        worker.execute(() -> {
            Context context = app();
            boolean stop = cmd.equals("stop");
            try {
                // Checked again here: the switches or the phone may have changed while the confirm screen was open.
                if (stop ? !VoiceControls.carCanStop(context) : !VoiceControls.carCanStart(context)) { toast("That's turned off in Settings › Voice & car. Nothing was sent."); return; }
                if (blocked()) { toast("Offline mode or App VPN is on. Nothing was sent."); return; }
                if (phoneLocked()) { toast("Unlock your phone first. Nothing was sent."); return; }
                Mining.command(context, id, cmd, null);
                if (stop) MiningAlerts.noteStopRequested(context, id);
                MiningAlerts.postControl(context, id, (stop ? "Mining stopped on " : "Mining started on ") + name + " from Android Auto");
                toast((stop ? "Stopping mining on " : "Starting mining on ") + name + ".");
                Thread.sleep(800);
            } catch (Mining.Failure failure) {
                toast(failure.phoneControlOff() ? "Phone control is off on " + name + ". Nothing was sent." : failure.offline ? name + " is offline. Nothing was changed." : "Couldn't reach " + name + ". Nothing was changed.");
            } catch (InterruptedException stopped) {
                Thread.currentThread().interrupt();
            } catch (Exception keyUnavailable) {
                toast("Unlock your phone first. Nothing was sent.");
            } finally {
                results.put(id, check(rig));
                busy = "";
                main.post(() -> { if (shown()) invalidate(); });
            }
        });
    }

    /** Confirm before anything is sent: an accidental tap does nothing. */
    static final class Confirm extends Screen {
        private final String name; private final boolean stop; private final Runnable go;
        Confirm(CarContext context, String name, boolean stop, Runnable go) { super(context); this.name = name; this.stop = stop; this.go = go; }
        @SuppressWarnings("deprecation")
        @NonNull @Override public Template onGetTemplate() {
            String text = stop ? "Stop mining on " + name + "?" : "Start mining on " + name + "? Only start if nothing else is mining on its GPUs.";
            return new MessageTemplate.Builder(text).setTitle(I18n.t(stop ? "Stop mining" : "Start mining")).setHeaderAction(Action.BACK)
                .addAction(new Action.Builder().setTitle(I18n.t(stop ? "Stop" : "Start")).setOnClickListener(() -> { getScreenManager().pop(); go.run(); }).build())
                .addAction(new Action.Builder().setTitle(I18n.t("Cancel")).setOnClickListener(() -> getScreenManager().pop()).build())
                .build();
        }
    }
}
