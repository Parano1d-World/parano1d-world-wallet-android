package org.parano1d.courier;

import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.File;

/**
 * Like iOS 166 background node refresh (the iOS node-sync task): while the app is closed,
 * Android may run the on-device node when the phone is charging on Wi-Fi, so the verified chain and the
 * token/NFT State are already close to current when the app opens. Public chain data only: no keys,
 * nothing is signed or sent. The app schedules it while it has a wallet; turning it off cancels it.
 *
 * iOS 238 #25: after the chain check, every wallet gets the light balance check and the same NOID alerts as in
 * the app, from the public addresses the app left for it (MainActivity.saveBackgroundWatch). Each balance is
 * verified on this phone; a result from an older block than the last one seen is ignored by WalletAlerts.
 */
public final class NodeSyncJob extends JobService {
    private static final int JOB_ID = 166;
    private volatile Thread worker;
    private volatile boolean stopped;

    static void schedule(Context context, boolean enabled) {
        JobScheduler scheduler = context.getSystemService(JobScheduler.class);
        if (scheduler == null) return;
        if (!enabled) { scheduler.cancel(JOB_ID); return; }
        if (scheduler.getPendingJob(JOB_ID) != null) return;
        JobInfo job = new JobInfo.Builder(JOB_ID, new ComponentName(context, NodeSyncJob.class))
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_UNMETERED)
            .setRequiresCharging(true)
            .setPeriodic(3 * 60 * 60 * 1000L) // the system decides the exact time
            .build();
        scheduler.schedule(job);
    }

    @Override public boolean onStartJob(JobParameters params) {
        I18n.init(this);
        File artifacts = new File(getFilesDir(), "artifacts"), chain = new File(getFilesDir(), "chain");
        if (!new File(artifacts, "legacy").isFile()) return false; // verification parameters not installed yet
        stopped = false;
        worker = new Thread(null, () -> {
            boolean retry = false;
            try {
                JSONObject result = new JSONObject(NativeCore.call(new JSONObject().put("op", "sync_once")
                    .put("artifacts", artifacts.getAbsolutePath()).put("data_dir", chain.getAbsolutePath()).toString()));
                retry = !result.optBoolean("ok") && result.optBoolean("network_unavailable");
                if (!retry) checkWallets(artifacts, chain);
            } catch (Throwable ignored) { }
            jobFinished(params, retry);
        }, "parano1d-node-sync", 64L << 20);
        worker.start();
        return true;
    }

    /** One light balance check per wallet (at most 9), each verified on this phone, feeding WalletAlerts. */
    private void checkWallets(File artifacts, File chain) {
        if (!WalletAlerts.on(this, WalletAlerts.BALANCE) && !WalletAlerts.on(this, WalletAlerts.SENDS)) return;
        JSONObject watch;
        try { watch = MainActivity.backgroundWatchStore(this).read(); } catch (Exception unreadable) { return; }
        JSONArray wallets = watch.optJSONArray("wallets");
        String seal = watch.optString("seal_hex");
        JSONObject settings = watch.optJSONObject("settings");
        if (wallets == null || wallets.length() == 0 || seal.length() != 64 || settings == null) return;
        for (int i = 0; i < wallets.length() && i < 9 && !stopped; i++) {
            try {
                JSONObject wallet = wallets.getJSONObject(i);
                String address = wallet.optString("address");
                if (!WalletKeys.validAddress(address)) continue;
                JSONObject found = MainActivity.withEndpoints(settings, new JSONObject().put("op", "wallet_sync")
                    .put("artifacts", artifacts.getAbsolutePath()).put("data_dir", chain.getAbsolutePath())
                    .put("rpc", settings.optString("rpc")).put("seed_hex", seal).put("owner_address", address)
                    .put("paranoid_mode", false).put("view_prefix", "background"));
                if (found.optBoolean("deferred") || !found.has("balance")) continue;
                long height = found.optLong("balance_height", found.optLong("height"));
                WalletAlerts.observeBalance(this, address, wallet.optString("name"), found.optString("balance"), height, false);
            } catch (Exception oneWalletFailed) { }
        }
    }

    @Override public boolean onStopJob(JobParameters params) {
        // The node's own transfer is resumable; the system stops us when charging or Wi-Fi ends.
        stopped = true;
        return true;
    }
}
