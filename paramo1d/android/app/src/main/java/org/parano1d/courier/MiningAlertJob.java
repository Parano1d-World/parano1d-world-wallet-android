package org.parano1d.courier;

import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Mining alerts while the app is closed: Android runs this about every 15 minutes or longer (the system decides;
 * battery saver can delay it). It asks each paired computer for its signed status and hands the answer to
 * MiningAlerts. Scheduled only while an alert is on, a computer is paired, and neither offline mode nor App VPN
 * is on. The rig keys only work while the phone is unlocked, so checks while it's locked are skipped, not
 * counted as offline. Nothing is signed except the read-only status request.
 */
public final class MiningAlertJob extends JobService {
    private static final int JOB_ID = 1126;
    private volatile Thread worker;

    static void schedule(Context context, boolean enabled) {
        JobScheduler scheduler = context.getSystemService(JobScheduler.class);
        if (scheduler == null) return;
        if (!enabled) { scheduler.cancel(JOB_ID); return; }
        if (scheduler.getPendingJob(JOB_ID) != null) return;
        scheduler.schedule(new JobInfo.Builder(JOB_ID, new ComponentName(context, MiningAlertJob.class))
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
            .setPeriodic(15 * 60 * 1000L) // Android's minimum; the system decides the exact time
            .setPersisted(false)
            .build());
    }
    static boolean scheduled(Context context) {
        JobScheduler scheduler = context.getSystemService(JobScheduler.class);
        return scheduler != null && scheduler.getPendingJob(JOB_ID) != null;
    }

    @Override public boolean onStartJob(JobParameters params) {
        I18n.init(this);
        Context context = getApplicationContext();
        if (!MiningAlerts.anyOn(context) || MiningAlerts.backgroundBlocked(context) || Mining.list(context).length() == 0) {
            schedule(context, false); return false;
        }
        worker = new Thread(() -> {
            JSONArray rigs = Mining.list(context);
            for (int i = 0; i < rigs.length() && !Thread.currentThread().isInterrupted(); i++) {
                JSONObject rig = rigs.optJSONObject(i); if (rig == null) continue;
                try { MiningAlerts.observe(context, rig, Mining.command(context, rig.optString("id"), "status", null)); }
                catch (Mining.Failure failure) { if (failure.offline) MiningAlerts.observeOffline(context, rig); }
                catch (Throwable locked) { /* phone locked or key unavailable: skip this check */ }
            }
            jobFinished(params, false);
        }, "parano1d-mining-alerts");
        worker.start();
        return true;
    }

    @Override public boolean onStopJob(JobParameters params) {
        Thread running = worker; if (running != null) running.interrupt();
        return false; // the next periodic run checks again
    }
}
