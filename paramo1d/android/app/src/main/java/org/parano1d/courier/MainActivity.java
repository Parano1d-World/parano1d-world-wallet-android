package org.parano1d.courier;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.webkit.JavascriptInterface;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import androidx.webkit.WebViewAssetLoader;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

public final class MainActivity extends Activity {
    private static java.lang.ref.WeakReference<MainActivity> active = new java.lang.ref.WeakReference<>(null);
    /** iOS 178: tells the open review which step it is on (shown under its spinner). */
    static void reviewStep(String text) {
        MainActivity activity = active.get(); if (activity == null) return;
        String script = "window.parano1dReviewStep?.(" + JSONObject.quote(text) + ")";
        activity.runOnUiThread(() -> { if (!activity.isDestroyed() && activity.pageReady) activity.web.evaluateJavascript(script, null); });
    }
    private WebView web;
    private static volatile long lastPageEnd; // when the page's process last ended (onRenderProcessGone)
    private AppLock appLock;
    private android.widget.FrameLayout root;
    private android.view.View lockScreen;
    private android.widget.FrameLayout launchScreen;
    private boolean lockScreenHasCredential;
    private boolean lockScreenDark;
    private String lockScreenLook = "";
    private String lockScreenCode = "";
    private android.widget.EditText lockCodeField;
    private boolean interfaceLoaded;
    private boolean pageReady;
    private boolean keyboardVisible;
    private boolean interfaceReady;
    private boolean backupPickerActive;
    private boolean entryPromptAttempted;
    private static final int QR_SCAN_REQUEST = 64, COLD_SCAN_REQUEST = 66;
    private volatile String pendingScanId, pendingScanKind;
    private final Set<Integer> unlockedSystemFlows = new HashSet<>();
    private static SecureStore store;
    private static android.content.Context application;
    private static JSONObject data;
    private String pendingBackup;
    private String pendingRestorePassword;
    /** iOS WalletSetupView: a new wallet's master key lives only in memory until the owner re-enters it (verify step). */
    private String pendingCreateKey; private long pendingCreateMs;
    private boolean notificationPermissionAsked;
    private static final String ORIGIN = "https://appassets.androidplatform.net";
    private static volatile Thread chatThread; private static volatile long chatTaskStarted;
    private static volatile boolean chargeChecking, giftChecking;
    /** 24 Dec: the gift card address the last gift_check found free of NFTs (GiftCardGuard). Only that card can be swept. */
    private static volatile String giftCleared;
    private static final ExecutorService chatWorker = new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS, new ArrayBlockingQueue<>(32)) {
        @Override protected void beforeExecute(Thread thread, Runnable task) { chatThread = thread; chatTaskStarted = android.os.SystemClock.elapsedRealtime(); }
        @Override protected void afterExecute(Runnable task, Throwable error) { chatTaskStarted = 0; }
    };
    static {
        // Debug builds only: if one task holds the single chat/state queue for over 10 s, log where it is (tag Paramo1dSlow).
        if (BuildConfig.DEBUG) { Thread watchdog = new Thread(() -> { while (true) { try { Thread.sleep(5000); } catch (InterruptedException stop) { return; }
            long began = chatTaskStarted; Thread worker = chatThread;
            if (began > 0 && worker != null && android.os.SystemClock.elapsedRealtime() - began > 10000) {
                StringBuilder trace = new StringBuilder("chat queue busy " + (android.os.SystemClock.elapsedRealtime() - began) + " ms");
                for (StackTraceElement frame : worker.getStackTrace()) trace.append("\n  at ").append(frame);
                android.util.Log.w("Paramo1dSlow", trace.toString());
            } } }, "chat-watchdog"); watchdog.setDaemon(true); watchdog.start(); }
    }
    // Like iOS build 163: deep proof verification gets a 64 MB stack instead of the default thread stack.
    // The node worker. Replaced (never shared) when a step runs past its deadline, so later steps never queue behind a
    // network call that doesn't return (wallet safety gate, 30 Nov: no network wait without a deadline).
    private static volatile ExecutorService chainWorker = newChainWorker();
    private static ExecutorService newChainWorker() { return new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS, new ArrayBlockingQueue<>(2), work -> new Thread(null, work, "parano1d-node", 64L << 20)); }
    /** Which chain step is current: a step's result is applied only if no newer step replaced it after a timeout. */
    private static volatile long chainGeneration;
    private static long chainStartedElapsed, chainDeadlineMs;
    private static String chainReplyId;
    private static MainActivity chainOwner;
    static long chainDeadline(String op) { return ChainPolicy.deadlineMs(op); }
    private static final ExecutorService deliveryWorker = new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS, new ArrayBlockingQueue<>(2));
    private static final ExecutorService inboxWorker = new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS, new ArrayBlockingQueue<>(1));
    private static final ExecutorService paymentDeliveryWorker = new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS, new ArrayBlockingQueue<>(2));
    private static final Set<String> sendingPayments = new HashSet<>();
    private static boolean deliveryBusy;
    private static boolean inboxBusy;
    private static final ConnectionAdvisor connectionAdvisor = new ConnectionAdvisor();
    private static long nextInboxAttempt;
    private static long connectionGeneration;
    private static volatile boolean publicChatEnabled = true;
    /** iOS 47 #49: the public room pauses while Parano1d mode is on (reads, posts, moderation). The Private-only choice
     *  itself is never changed, so turning the mode off brings the room and its history back. */
    static boolean publicRoomOn() { return data != null && data.optBoolean("public_chat", true) && !data.optBoolean("paranoid_mode"); }
    private static volatile boolean visible;
    private static String activeConversation = "";
    private static boolean paymentFlow;
    private static long paymentFlowSince, lastReceiptBlock;
    /** iOS 235: background receipt work waits while a payment is being written or reviewed (5 minutes at most). */
    static boolean receiptWorkPaused() { return ChainPolicy.paymentPause(paymentFlow, paymentFlowSince, System.currentTimeMillis()); }
    private static boolean walletVisible;
    private static long nextNodeAttempt;
    private static PendingChain pendingChain;
    private static PendingChain pendingRefresh;
    private static volatile String activeChainOperation = "";
    private static boolean restartingWalletRoute;
    private final android.os.Handler nodeTimer = new android.os.Handler(android.os.Looper.getMainLooper());
    private final android.content.BroadcastReceiver screenOff = new android.content.BroadcastReceiver() {
        @Override public void onReceive(android.content.Context context, Intent intent) { pauseNode(); }
    };
    private static final class PendingChain {
        final MainActivity owner; final String id; final JSONObject request;
        PendingChain(MainActivity owner,String id,JSONObject request) { this.owner=owner;this.id=id;this.request=request; }
    }
    /** Auto-lock while the app is open: locks after the chosen period without a tap or key press. */
    private final Runnable lockWatch = new Runnable() {
        @Override public void run() {
            if (!visible || appLock == null) return;
            // iOS 227: a payment being reviewed or sent counts as activity, so the app doesn't auto-lock mid-payment.
            if (paymentFlow || !sendingPayments.isEmpty()) AppLock.used();
            if (!appLock.authenticating() && (lockScreen == null || lockScreen.getVisibility() != android.view.View.VISIBLE) && appLock.needsUnlock()) { appLock.lock(); pauseNode(); showLockScreen(); forgetSealedWallet(); }
            nodeTimer.postDelayed(this, 5000);
        }
    };
    private final Runnable nodeTick = new Runnable() {
        @Override public void run() {
            try { chatWorker.execute(MainActivity::stopOverdueChainStep); } catch (RuntimeException ignored) {}
            try { chatWorker.execute(MainActivity::indexPendingHeights); } catch (RuntimeException ignored) {}
            try { chatWorker.execute(MainActivity::settleExpiredPayments); } catch (RuntimeException ignored) {}
            try { chatWorker.execute(MainActivity.this::meshHelperTick); } catch (RuntimeException ignored) {}
            if (!nodeAllowed()) { pauseNode(); return; }
            try { chatWorker.execute(() -> { try {
                if (data==null || offline() || !data.has("seed_hex") && !watchMode() || data.getJSONObject("chain").optBoolean("running") || pendingChain!=null || paymentFlow && !verifiedBlockOld() || giftChecking || System.currentTimeMillis()<nextNodeAttempt || !nodeAllowed() || !data.optBoolean("paranoid_mode") && data.getJSONObject("settings").optString("rpc").isEmpty()) return;
                if(!data.getJSONObject("chain").has("height") && !walletVisible && !data.optBoolean("paranoid_mode")) return;
                if (routeOn() && (!protectedRoute || tunnelStarting || !tunnelState.optBoolean("connected"))) return;
                startChainAction(null,new JSONObject().put("op","sync"),true);
            } catch(Exception ignored) {} }); } catch(RuntimeException ignored) {}
            nodeTimer.postDelayed(this,3000);
        }
    };
    private static final android.os.Handler deliveryTimer = new android.os.Handler(android.os.Looper.getMainLooper());
    private static volatile boolean protectedRoute;
    private static boolean tunnelStarting;
    private static boolean pendingProtection;
    private static long nextProtectionAttempt;
    private static int protectionFailures;
    private static JSONObject tunnelState = new JSONObject();
    /** Fields that say a payment was approved on the Wear OS watch (audit 176). Never accepted from the WebView. */
    static final String[] WATCH_APPROVAL_FIELDS = {"watch", "confirmed_to", "confirmed_amount_micronoid", "confirmed_review_id"};
    private static final Set<String> CHAIN_ACTIONS = new HashSet<>(java.util.Arrays.asList("sync", "payment_preview", "payment_send", "receipt_verify", "broadcast_preview", "broadcast_send", "asset_sync", "asset_send_prepare", "asset_send_approve", "asset_send_retry", "asset_reconcile"));
    // Token/NFT reads (local verified State) and hash-checked artwork run beside wallet work, like iOS 163.
    /** Mining requests to parano1dworld.com (iOS 185): off the chat worker so a slow rig never delays messages. */
    private static final ExecutorService miningWorker = new ThreadPoolExecutor(2, 2, 30, TimeUnit.SECONDS, new ArrayBlockingQueue<>(16));
    // On-device translation: its own thread, so a language download never holds up chat (owner, 10 Dec).
    private static final ExecutorService translateWorker = new ThreadPoolExecutor(1, 1, 30, TimeUnit.SECONDS, new ArrayBlockingQueue<>(8));
    private static final ExecutorService assetWorker = new ThreadPoolExecutor(4, 4, 30, TimeUnit.SECONDS, new ArrayBlockingQueue<>(64), work -> new Thread(null, work, "parano1d-assets", 32L << 20));

    @Override public void onCreate(Bundle bundle) {
        super.onCreate(bundle);
        I18n.init(this);
        // ONE staking approvals (13 Dec): internal edition only, until a phone test passes; the Play edition answers 4200.
        AssetSend.stakingApprovals = getPackageName().endsWith(".internal");
        CrashReports.install(this);
        active = new java.lang.ref.WeakReference<>(this);
        application = getApplicationContext();
        connectionAdvisor.suppressUntil(application.getSharedPreferences("interface",MODE_PRIVATE).getLong("vpn_hint_until",0));
        appLock = new AppLock(this);
        applySystemTheme(getSharedPreferences("interface",MODE_PRIVATE).getString("theme","system"));
        applyCapturePolicy();
        if (store == null) store = new SecureStore(getApplicationContext());
        web = new WebView(this);
        WebSettings settings = web.getSettings(); settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(false); settings.setAllowFileAccess(false); settings.setAllowContentAccess(false);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        // Text follows the phone's font size (Settings > Display > Font size), up to Android's largest (200%).
        settings.setTextZoom(Math.max(50, Math.min(200, Math.round(getResources().getConfiguration().fontScale * 100))));
        settings.setSupportMultipleWindows(false); settings.setJavaScriptCanOpenWindowsAutomatically(false);
        WebView.setWebContentsDebuggingEnabled(BuildConfig.DEBUG);
        File translateRoot = translateRoot();
        // /tmodels/ serves only the language files this phone downloaded and checked (TranslateModels); never the network.
        WebViewAssetLoader loader = new WebViewAssetLoader.Builder().addPathHandler("/assets/", new WebViewAssetLoader.AssetsPathHandler(this))
            .addPathHandler("/tmodels/", new WebViewAssetLoader.InternalStoragePathHandler(this, translateRoot)).build();
        web.setWebViewClient(new WebViewClient() {
            @Override public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                if (request.getUrl().getHost() != null && request.getUrl().getHost().equals("appassets.androidplatform.net")) {
                    WebResourceResponse local = loader.shouldInterceptRequest(request.getUrl());
                    // The translation engine is compiled WebAssembly; the browser only streams it with its proper type.
                    if (local != null && request.getUrl().getPath() != null && request.getUrl().getPath().endsWith(".wasm")) local.setMimeType("application/wasm");
                    return local;
                }
                return new WebResourceResponse("text/plain", "utf-8", 403, "External resources blocked", java.util.Collections.emptyMap(), new java.io.ByteArrayInputStream(new byte[0]));
            }
            @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) { return !request.getUrl().toString().startsWith(ORIGIN + "/assets/"); }
            @Override public void onPageFinished(WebView view, String url) { pageReady = true; web.evaluateJavascript("window.paramo1dKeyboard?.(" + keyboardVisible + ")", null); handleContactIntent(getIntent()); }
            /**
             * The page runs in its own process, which Android can end: the phone ran short of memory (a large
             * translation model makes that likelier), or Android System WebView was updated. Left unhandled, Android
             * then closes the whole app as a crash. Handled here: only the screen is rebuilt; the wallet, the node and
             * message delivery live outside the page and carry on (11 Dec review). If it ends again straight away the
             * app closes quietly instead of restarting in a loop.
             */
            @Override public boolean onRenderProcessGone(WebView view, android.webkit.RenderProcessGoneDetail detail) {
                long now = android.os.SystemClock.elapsedRealtime(); boolean again = lastPageEnd != 0 && now - lastPageEnd < 15_000; lastPageEnd = now;
                android.util.Log.w("Paramo1dWallet", "page process ended (" + (detail != null && detail.didCrash() ? "crash" : "ended by the system") + ")" + (again ? ", again: closing" : ": rebuilding the screen"));
                pageReady = false;
                try { if (root != null) root.removeView(view); } catch (Exception ignored) { }
                if (isFinishing() || isDestroyed()) return true;
                if (again) finish(); else recreate();
                return true;
            }
        });
        web.addJavascriptInterface(new Bridge(), "Paramo1d");
        root = new android.widget.FrameLayout(this);
        root.addView(web, new android.widget.FrameLayout.LayoutParams(-1, -1));
        root.setOnApplyWindowInsetsListener((view, insets) -> {
            boolean visible = android.os.Build.VERSION.SDK_INT >= 30
                ? insets.isVisible(android.view.WindowInsets.Type.ime())
                : insets.getSystemWindowInsetBottom() > insets.getStableInsetBottom() + Math.round(96 * getResources().getDisplayMetrics().density);
            if (keyboardVisible != visible) {
                keyboardVisible = visible;
                if (pageReady) web.evaluateJavascript("window.paramo1dKeyboard?.(" + visible + ")", null);
            }
            if (android.os.Build.VERSION.SDK_INT >= 35) {
                android.graphics.Insets bars = insets.getInsets(android.view.WindowInsets.Type.systemBars() | android.view.WindowInsets.Type.displayCutout());
                android.graphics.Insets keyboard = insets.getInsets(android.view.WindowInsets.Type.ime());
                view.setPadding(bars.left, bars.top, bars.right, Math.max(bars.bottom, keyboard.bottom));
            }
            return insets;
        });
        setContentView(root);
        registerBackHandler();
        applySystemTheme(getSharedPreferences("interface",MODE_PRIVATE).getString("theme","system"));
        android.content.IntentFilter screenFilter=new android.content.IntentFilter(Intent.ACTION_SCREEN_OFF);
        if (android.os.Build.VERSION.SDK_INT>=33) registerReceiver(screenOff,screenFilter,RECEIVER_NOT_EXPORTED); else registerReceiver(screenOff,screenFilter);
        if (appLock.needsUnlock()) showLockScreen(); else openInterface();
    }

    @Override protected void onNewIntent(Intent intent) { super.onNewIntent(intent); setIntent(intent); handleContactIntent(intent); }
    @Override public void startActivityForResult(Intent intent, int request) {
        if ((request == 62 || request == 63 || request == QR_SCAN_REQUEST || request == COLD_SCAN_REQUEST) && appLock != null && !appLock.needsUnlock()) unlockedSystemFlows.add(request);
        super.startActivityForResult(intent, request);
    }
    @Override protected void onResume() {
        super.onResume(); visible = true; pauseAfterChain = false;
        nodeTimer.removeCallbacks(forgetWhenAway);
        if (store != null && (store.sealed() || store.vaultOpen()) && (awayExpired() || appLock != null && appLock.needsUnlock())) forgetSealedWallet();
        awayStartedMs = 0;
        reloadRoom(false);
        if (WALLET_LINK && WalletLinkHub.host != null) WalletLinkHub.wake(); // 13 Dec (iOS A3b): ask the relay at once, so a waiting site request shows
        watchReach(); scheduleReach(1000);
        nodeTimer.removeCallbacks(lockWatch); nodeTimer.postDelayed(lockWatch, 5000);
        nodeTimer.removeCallbacks(miningTick); nodeTimer.postDelayed(miningTick, 3000);
        if (appLock != null && !appLock.authenticating()) {
            if (appLock.needsUnlock()) { showLockScreen(); root.postOnAnimation(this::maybeUnlock); }
            else openInterface();
        }
        deliveryPoll();
    }
    @Override protected void onPause() {
        visible = false;
        awayStartedMs = android.os.SystemClock.elapsedRealtime();
        if (store != null && (store.sealed() || store.vaultOpen())) { nodeTimer.removeCallbacks(forgetWhenAway); nodeTimer.postDelayed(forgetWhenAway, Math.max(1000L, AppLock.awaySeconds(this) * 1000L + 500L)); }
        pauseNode();
        nodeTimer.removeCallbacks(miningTick);
        // Mining alerts while closed: only with an alert on, a computer paired, and neither offline mode nor App VPN.
        if (data != null) getSharedPreferences("interface", MODE_PRIVATE).edit().putBoolean("orange", data.optBoolean("paranoid_mode")).apply();
        // Before the wallet has loaded (left at the lock screen) the last saved answer stays: it must not turn the block off.
        try { if (data != null) MiningAlerts.setBackgroundBlocked(this, networkBlockedNow()); MiningAlerts.reschedule(this); } catch (Exception ignored) { }
        if (appLock != null) { if (!appLock.authenticating()) entryPromptAttempted = false; appLock.backgrounded(); if ((AppLock.enabled(this) || AppCode.isSet(this)) && new File(getFilesDir(), "identity.pmc").isFile()) showLockScreen(); }
        super.onPause();
    }
    @Override protected void onStop() {
        entryPromptAttempted = false;
        try { chatWorker.execute(MainActivity::saveBackgroundWatch); } catch (RuntimeException busy) { }
        super.onStop();
    }
    @Override public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        if (focused && root != null) root.postOnAnimation(this::maybeUnlock);
    }
    private void maybeUnlock() {
        // With an app PIN or password the lock screen asks for it; the phone's screen lock is a button there (iOS).
        if (visible && hasWindowFocus() && appLock != null && appLock.needsUnlock() && !appLock.authenticating() && !entryPromptAttempted && !AppCode.isSet(this)) unlockInterface();
    }
    private void unlockInterface() {
        entryPromptAttempted = true;
        appLock.authenticate(this::openInterface, this::showLockScreen);
    }
    // iOS 68 key passphrase: a sealed wallet opens only after its passphrase, before the interface loads.
    /** iOS 68: with a key passphrase, the wallet record and its derived key leave memory when the wallet locks, so the
     *  passphrase is asked again on the next unlock. Waits (up to 10 minutes) while a wallet step or payment is in
     *  progress. Background messages and checks wait until the wallet is opened again. */
    private static volatile boolean sealClosing;
    private static volatile int sealOpenings;
    private static void forgetSealedWallet() {
        if (store == null || !(store.sealed() || store.vaultOpen())) return;
        // Build 170 (owner decision A): with the vault in use, the record key leaves memory too, as on iOS.
        sealClosing = store.sealed(); forgetSealedWallet(0, sealOpenings);
    }
    private static void forgetSealedWallet(int attempt, int opening) {
        Runnable retry = () -> forgetSealedWallet(attempt + 1, opening);
        try { chatWorker.execute(() -> {
            try {
                if (opening != sealOpenings) return; // opened again with the passphrase meanwhile
                if (store == null || !(store.sealed() || store.vaultOpen())) { sealClosing = false; return; }
                if (data == null) { store.forgetKey(); store.lockVault(); sealClosing = false; return; }
                boolean busy = data.getJSONObject("chain").optBoolean("running") || pendingChain != null || pendingRefresh != null || !sendingPayments.isEmpty() || paymentFlow;
                if (busy && attempt < 120) { deliveryTimer.postDelayed(retry, 5000); return; }
                try { store.save(data); } catch (Exception ignored) { }
                store.forgetKey(); store.lockVault(); data = null; publicChatEnabled = false; sealClosing = false;
                android.util.Log.i("Paramo1dWallet", "The wallet closed while locked");
            } catch (Exception ignored) { }
        }); } catch (RuntimeException busy) { deliveryTimer.postDelayed(retry, 5000); }
    }
    /** True when the app has been away for the auto-lock period (the wallet closes then even without an app lock). */
    private boolean awayExpired() { return awayStartedMs > 0 && android.os.SystemClock.elapsedRealtime() - awayStartedMs >= AppLock.awaySeconds(this) * 1000L; }
    private long awayStartedMs;
    private final Runnable forgetWhenAway = () -> { if (!visible) forgetSealedWallet(); };
    // ---- Build 170 vault unlock (see SecureStore and the design notes) ----
    private static boolean recentlyAuthenticated() { return android.os.SystemClock.elapsedRealtime() - AppLock.authenticatedAt < 25_000L; }
    private boolean vaultOpening;
    /** The vault is closed: open it with the fingerprint or screen lock just used, or ask for one (the app code screen offers both). */
    private void openVault() {
        if (vaultOpening) return;
        if (!recentlyAuthenticated() || !store.deviceWrapped()) {
            appLock.lock(); showLockScreen();
            if (!AppCode.isSet(this)) root.postOnAnimation(this::maybeUnlock);
            return;
        }
        vaultOpening = true;
        try { chatWorker.execute(() -> {
            String problem = null;
            try { store.openWithDevice(application); sealOpenings++; }
            catch (Exception failed) { problem = failed instanceof android.security.keystore.KeyPermanentlyInvalidatedException || failed.getCause() instanceof android.security.keystore.KeyPermanentlyInvalidatedException
                ? "This phone's screen lock changed, so it can't open the wallet any more. Use your app code." : "Use your app code to unlock the wallet."; }
            final String failed = problem;
            runOnUiThread(() -> {
                vaultOpening = false;
                if (failed == null) { openInterface(); return; }
                AppLock.authenticatedAt = 0; appLock.lock(); showLockScreen();
                android.widget.Toast.makeText(this, I18n.t(failed), android.widget.Toast.LENGTH_LONG).show();
            });
        }); } catch (RuntimeException busy) { vaultOpening = false; }
    }
    /** First unlock on 170 by fingerprint or screen lock: the 169 record moves into the vault (read back and compared first). */
    private void moveIntoVault() {
        try { chatWorker.execute(() -> {
            try { store.openWithDevice(application); if (store.vaultOpen()) android.util.Log.i("Paramo1dWallet", "Wallet moved into the vault"); }
            catch (Exception failed) { android.util.Log.w("Paramo1dWallet", "Vault move not done: " + failed.getClass().getSimpleName()); }
        }); } catch (RuntimeException busy) { }
    }
    /** After the app code was checked: opens the vault with it (or moves a 169 record in), and adds its key if missing. */
    private String openVaultWithCode(String code) {
        try { store.openWithCode(application, code); if (store.vaultOpen()) sealOpenings++; return null; }
        catch (Exception failed) { return failed.getMessage() == null ? "The wallet couldn't be opened." : failed.getMessage(); }
    }
    private static boolean deviceWrapAsked;
    /** Once per run: after an app-code unlock, the fingerprint or screen lock is added as the second way in (like iOS's two copies). */
    private void offerDeviceWrap() {
        if (deviceWrapAsked || store == null || !store.vaultOpen() || store.deviceWrapped() || !AppLock.available(this)) return;
        deviceWrapAsked = true;
        appLock.confirm("Add your screen lock as a second way to open this wallet", () -> { final SecureStore s = store; try { chatWorker.execute(() -> s.addDeviceWrap(application)); } catch (RuntimeException busy) { } openInterface(); }, this::openInterface);
    }
    /** The key passphrase screen (iOS 68), styled like the lock screen: the wallet opens only after its passphrase. */
    private android.view.View passphraseScreen;
    private void showPassphraseGate() {
        if (isFinishing() || root == null) return;
        if (passphraseScreen != null && passphraseScreen.getVisibility() == android.view.View.VISIBLE) return;
        if (launchScreen != null) launchScreen.setVisibility(android.view.View.GONE);
        if (web != null) web.setVisibility(android.view.View.INVISIBLE);
        if (lockScreen != null) lockScreen.setVisibility(android.view.View.GONE);
        getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
        if (passphraseScreen != null) root.removeView(passphraseScreen);
        float dp = getResources().getDisplayMetrics().density; int padding = (int) (28 * dp);
        String theme = getSharedPreferences("interface", MODE_PRIVATE).getString("theme", "system");
        boolean terminal = theme.equals("terminal"), orange = getSharedPreferences("interface", MODE_PRIVATE).getBoolean("orange", false);
        boolean dark = terminal || theme.equals("dark") || theme.equals("system") && (getResources().getConfiguration().uiMode & android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES;
        int ink = dark ? Color.rgb(238,246,239) : Color.rgb(7,18,13), muted = Color.argb(190, Color.red(ink), Color.green(ink), Color.blue(ink));
        android.widget.LinearLayout panel = new android.widget.LinearLayout(this); panel.setOrientation(android.widget.LinearLayout.VERTICAL); panel.setGravity(android.view.Gravity.CENTER);
        panel.setPadding(padding, padding, padding, padding); panel.setBackgroundColor(dark ? Color.rgb(7,12,10) : Color.rgb(246,246,238));
        android.widget.ImageView logo = new android.widget.ImageView(this); logo.setImageResource(dark ? R.drawable.parano1d_logo_dark : R.drawable.parano1d_logo_light); logo.setImportantForAccessibility(android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        panel.addView(logo, new android.widget.LinearLayout.LayoutParams((int) (164 * dp), (int) (110 * dp)));
        android.widget.TextView title = new android.widget.TextView(this); title.setText(I18n.t("Key passphrase.")); title.setTextSize(30); title.setTextColor(ink); title.setGravity(android.view.Gravity.CENTER); title.setTypeface(android.graphics.Typeface.SERIF);
        panel.addView(title, new android.widget.LinearLayout.LayoutParams(-1, -2));
        android.widget.TextView line = new android.widget.TextView(this); line.setText(I18n.t("This wallet's key is sealed with a key passphrase. Enter it to open the wallet.")); line.setTextSize(15); line.setTextColor(muted); line.setGravity(android.view.Gravity.CENTER); line.setLineSpacing(0, 1.2f);
        android.widget.LinearLayout.LayoutParams lineLayout = new android.widget.LinearLayout.LayoutParams(-1, -2); lineLayout.bottomMargin = (int) (18 * dp); panel.addView(line, lineLayout);
        android.widget.EditText field = new android.widget.EditText(this);
        field.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        field.setGravity(android.view.Gravity.CENTER); field.setTextSize(18); field.setTextColor(ink); field.setHint(I18n.t("Key passphrase")); field.setHintTextColor(Color.argb(90, Color.red(ink), Color.green(ink), Color.blue(ink)));
        field.setContentDescription(I18n.t("Key passphrase")); field.setImportantForAutofill(android.view.View.IMPORTANT_FOR_AUTOFILL_NO); field.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(1024)});
        panel.addView(field, new android.widget.LinearLayout.LayoutParams(-1, -2));
        android.widget.TextView error = new android.widget.TextView(this); error.setTextColor(Color.rgb(255,155,54)); error.setTextSize(14); error.setGravity(android.view.Gravity.CENTER); error.setVisibility(android.view.View.GONE);
        panel.addView(error, new android.widget.LinearLayout.LayoutParams(-1, -2));
        android.widget.Button unlock = new android.widget.Button(this); unlock.setText(I18n.t("Open wallet")); unlock.setAllCaps(false); unlock.setTextColor(Color.rgb(7,18,13));
        android.graphics.drawable.GradientDrawable shape = new android.graphics.drawable.GradientDrawable(); shape.setColor(Color.rgb(0,255,128)); shape.setCornerRadius(12 * dp);
        unlock.setBackground(new android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x2807120d), shape, null)); unlock.setMinHeight((int) (48 * dp));
        android.widget.LinearLayout.LayoutParams unlockLayout = new android.widget.LinearLayout.LayoutParams(-1, -2); unlockLayout.topMargin = (int) (16 * dp); panel.addView(unlock, unlockLayout);
        Runnable submit = () -> {
            String phrase = field.getText().toString();
            if (phrase.isEmpty() || !unlock.isEnabled()) return;
            unlock.setEnabled(false); unlock.setText(I18n.t("Checking… this takes a moment")); error.setVisibility(android.view.View.GONE);
            try { chatWorker.execute(() -> {
                String problem = null;
                try {
                    // Still open in memory (closing waited for a payment): the passphrase is checked all the same.
                    if (store.sealed()) store.verifyPassphrase(phrase);
                    else { JSONObject opened = store.openSeal(phrase); if (data == null) { data = opened; initializeFields(); } }
                    sealOpenings++; sealClosing = false;
                } catch (Exception wrong) { problem = wrong.getMessage() == null || wrong.getMessage().isEmpty() ? "Wrong key passphrase." : wrong.getMessage(); }
                final String failed = problem;
                runOnUiThread(() -> {
                    unlock.setEnabled(true); unlock.setText(I18n.t("Open wallet"));
                    if (failed == null) { field.setText(""); closePassphraseScreen(); openInterface(); return; }
                    field.selectAll(); error.setText(I18n.t(failed)); error.setVisibility(android.view.View.VISIBLE); error.announceForAccessibility(I18n.t(failed));
                });
            }); } catch (RuntimeException busy) { unlock.setEnabled(true); unlock.setText(I18n.t("Open wallet")); }
        };
        unlock.setOnClickListener(v -> submit.run());
        field.setOnEditorActionListener((v, action, event) -> { submit.run(); return true; });
        android.widget.Button forgot = new android.widget.Button(this, null, android.R.attr.borderlessButtonStyle); forgot.setText(I18n.t("Forgot key passphrase?")); forgot.setAllCaps(false); forgot.setTextSize(13); forgot.setTextColor(muted);
        forgot.setOnClickListener(v -> { field.setText(""); forgotPassphrase(error); });
        panel.addView(forgot, new android.widget.LinearLayout.LayoutParams(-1, -2));
        android.widget.TextView note = new android.widget.TextView(this);
        note.setText(I18n.t("No one can recover or reset a key passphrase. Until the wallet is opened, messages and balance checks wait."));
        note.setTextSize(13); note.setTextColor(muted); note.setGravity(android.view.Gravity.CENTER); note.setLineSpacing(0, 1.2f);
        android.widget.LinearLayout.LayoutParams noteLayout = new android.widget.LinearLayout.LayoutParams(-1, -2); noteLayout.topMargin = (int) (16 * dp); panel.addView(note, noteLayout);
        android.widget.ScrollView scroll = new android.widget.ScrollView(this); scroll.setFillViewport(true); scroll.addView(panel, new android.widget.ScrollView.LayoutParams(-1, -2));
        passphraseScreen = terminal ? TerminalLook.wrapLock(this, scroll, orange) : scroll;
        root.addView(passphraseScreen, new android.widget.FrameLayout.LayoutParams(-1, -1));
        field.requestFocus();
    }
    private void closePassphraseScreen() { if (passphraseScreen != null) { passphraseScreen.setVisibility(android.view.View.GONE); root.removeView(passphraseScreen); passphraseScreen = null; } }
    /** iOS 68 "Forgot the key passphrase": after fresh device authentication, only this phone's sealed record is removed,
     *  never while a payment may be unsettled. The same wallet must then be restored from its recovery key. */
    private void forgotPassphrase(android.widget.TextView error) {
        Runnable show = () -> { error.setVisibility(android.view.View.VISIBLE); error.announceForAccessibility(I18n.t(error.getText())); };
        if (store.unsettledPayment(System.currentTimeMillis())) { error.setText(I18n.t("A payment from this wallet may not have settled yet. Try again after it has confirmed or expired (about 2 hours after it was made).")); show.run(); return; }
        if (!AppLock.available(this)) { error.setText(I18n.t("Set a phone screen lock first: removing the sealed wallet needs it. Your funds are safe on the blockchain.")); show.run(); return; }
        String address = store.sealedAddress();
        String shown = address.length() > 16 ? address.substring(0, 10) + "…" + address.substring(address.length() - 6) : address;
        new android.app.AlertDialog.Builder(this).setTitle(I18n.t("Remove this phone's sealed wallet?"))
            .setMessage(I18n.t("This removes the sealed wallet record from this phone: its keys, accounts, contacts, chat history and settings. Funds stay on the blockchain.\n\nThen restore the same wallet" + (shown.isEmpty() ? "" : " (" + shown + ")") + " with its recovery key. A different wallet can't be restored here until that one is."))
            .setNegativeButton(I18n.t("Cancel"), null)
            .setPositiveButton(I18n.t("Remove"), (dialog, which) -> appLock.confirm("Remove this phone's sealed wallet", () -> chatWorker.execute(() -> {
                String problem = null;
                try {
                    if (store.unsettledPayment(System.currentTimeMillis())) throw new Exception("A payment from this wallet may not have settled yet.");
                    synchronized (MainActivity.class) { store.forgetSealed(); data = new JSONObject(); initializeFields(); sealOpenings++; sealClosing = false; }
                } catch (Exception failed) { problem = failed.getMessage(); }
                final String failed = problem;
                runOnUiThread(() -> { if (failed != null) { error.setText(I18n.t(failed)); show.run(); return; } closePassphraseScreen(); appLock.opened(); openInterface(); });
            }), () -> { })).show();
    }
    private void openInterface() {
        // Build 170 vault: the record opens only through a fingerprint, the screen lock or the app code (owner decision A).
        if (store != null && store.vaultLocked()) { openVault(); return; }
        if (store != null && !store.vaultInUse() && store.vaultEligible() && recentlyAuthenticated()) moveIntoVault();
        if (store != null && store.vaultOpen() && recentlyAuthenticated()) { final SecureStore s = store; try { chatWorker.execute(() -> s.addDeviceWrap(application)); } catch (RuntimeException busy) { } }
        if (store != null && (sealClosing || data == null && store.locked())) { showPassphraseGate(); return; }
        // The code field's keyboard must not stay open over the wallet after unlocking.
        if (lockCodeField != null) { android.view.inputmethod.InputMethodManager keyboard = getSystemService(android.view.inputmethod.InputMethodManager.class); if (keyboard != null) keyboard.hideSoftInputFromWindow(lockCodeField.getWindowToken(), 0); lockCodeField.clearFocus(); }
        appLock.opened();
        entryPromptAttempted = false;
        if (lockScreen != null) lockScreen.setVisibility(android.view.View.GONE);
        web.setVisibility(android.view.View.VISIBLE);
        if (!interfaceReady) showLaunchScreen();
        applyCapturePolicy();
        if (!interfaceLoaded) { interfaceLoaded = true; web.loadUrl(ORIGIN + "/assets/index.html"); }
        else { if (pageReady) handleContactIntent(getIntent()); chatWorker.execute(() -> { try { if (data != null) publishView(); } catch (Exception ignored) {} }); }
        if (visible) { nextNodeAttempt=0;nodeControl(true); nodeTimer.removeCallbacks(nodeTick); nodeTimer.postDelayed(nodeTick,1000); }
    }
    private void showLaunchScreen() {
        if (launchScreen == null) {
            launchScreen = new android.widget.FrameLayout(this);
            int size = Math.round(200 * getResources().getDisplayMetrics().density);
            String launchTheme = getSharedPreferences("interface", MODE_PRIVATE).getString("theme", "system");
            boolean launchDark = launchTheme.equals("dark") || launchTheme.equals("system") && (getResources().getConfiguration().uiMode & android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES;
            android.widget.ImageView coin = new android.widget.ImageView(this); coin.setImageResource(launchDark ? R.drawable.parano1d_logo_dark : R.drawable.parano1d_logo_light); coin.setContentDescription(I18n.t("Opening Parano1d World"));
            launchScreen.addView(coin, new android.widget.FrameLayout.LayoutParams(Math.round(size * 1.5f), size, android.view.Gravity.CENTER));
            root.addView(launchScreen, new android.widget.FrameLayout.LayoutParams(-1, -1));
        }
        applySystemTheme(getSharedPreferences("interface", MODE_PRIVATE).getString("theme", "system"));
        launchScreen.setVisibility(android.view.View.VISIBLE); launchScreen.bringToFront();
    }
    private void hideLaunchScreen() {
        interfaceReady = true;
        if (launchScreen == null) return;
        android.widget.FrameLayout finished = launchScreen; launchScreen = null;
        if (android.animation.ValueAnimator.areAnimatorsEnabled() && finished.isShown()) finished.animate().alpha(0).setDuration(160).withEndAction(() -> root.removeView(finished)).start();
        else root.removeView(finished);
    }
    private boolean nodeAllowed() {
        return visible && appLock!=null && !appLock.needsUnlock() && !getSystemService(android.app.KeyguardManager.class).isDeviceLocked() && getSystemService(android.os.PowerManager.class).isInteractive();
    }
    private static void nodeControl(boolean active) {
        try { NativeCore.call(new JSONObject().put("op","node_active").put("active",active).toString()); } catch(Throwable ignored) {}
    }
    /** iOS 38/237 #15: going to the background (or the screen turning off) lets a running chain check finish, then the
     *  node pauses; the step's own deadline still bounds it. Nothing new starts while paused. */
    private static volatile boolean pauseAfterChain;
    private void pauseNode() {
        nodeTimer.removeCallbacks(nodeTick); walletScreenAwake(false);
        if (meshRefresh != null) meshRefresh.help(false); // helping stops whenever the app is paused or locked
        if (activeChainOperation != null && !activeChainOperation.isEmpty()) pauseAfterChain = true; else nodeControl(false);
        if(BuildConfig.DEBUG) android.util.Log.d("Paramo1dNode","Paused");
    }
    private void showLockScreen() {
        closeApprovalSheet();
        if (root == null) return;
        if (web != null && pageReady) web.evaluateJavascript("window.parano1dLocked?.()", null); // the page drops gift card links and codes
        if (WALLET_LINK) WalletLinkHub.pauseAll(); // nothing answers websites while locked; links resume after unlock
        AssetSend.forget(); // a token or NFT review waiting for approval is dropped when the wallet locks
        if (meshRefresh != null) meshRefresh.stopRequest(); // nothing is offered over Bluetooth while locked
        if (launchScreen != null) launchScreen.setVisibility(android.view.View.GONE);
        web.setVisibility(android.view.View.INVISIBLE);
        getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
        boolean secure = AppLock.available(this);
        String theme = getSharedPreferences("interface", MODE_PRIVATE).getString("theme", "system");
        boolean terminal = theme.equals("terminal"), orange = getSharedPreferences("interface", MODE_PRIVATE).getBoolean("orange", false);
        boolean dark = terminal || theme.equals("dark") || theme.equals("system") && (getResources().getConfiguration().uiMode & android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES;
        String codeKind = AppCode.isSet(this) ? AppCode.kind(this) + (AppLock.enabled(this) ? "+device" : "") : "";
        String look = terminal ? (orange ? "terminal+orange" : "terminal") : "";
        if (lockScreen != null && !look.equals(lockScreenLook)) { root.removeView(lockScreen); lockScreen = null; }
        if (lockScreen != null && (secure != lockScreenHasCredential || dark != lockScreenDark || !codeKind.equals(lockScreenCode))) { root.removeView(lockScreen); lockScreen = null; }
        if (lockScreen == null && !codeKind.isEmpty()) { lockScreenHasCredential = secure; lockScreenDark = dark; lockScreenCode = codeKind; lockScreen = codeLockScreen(AppCode.kind(this), secure && AppLock.enabled(this), dark); if (terminal) lockScreen = TerminalLook.wrapLock(this, lockScreen, orange); lockScreenLook = look; root.addView(lockScreen, new android.widget.FrameLayout.LayoutParams(-1,-1)); }
        if (lockScreen == null) {
            lockScreenHasCredential = secure; lockScreenDark = dark; lockScreenCode = "";
            int ink = dark ? Color.rgb(238,246,239) : Color.rgb(7,18,13);
            android.widget.LinearLayout panel = new android.widget.LinearLayout(this); panel.setOrientation(android.widget.LinearLayout.VERTICAL); panel.setGravity(android.view.Gravity.CENTER); int padding = (int)(28 * getResources().getDisplayMetrics().density); panel.setPadding(padding,padding,padding,padding); panel.setBackgroundColor(dark ? Color.rgb(16,20,19) : Color.rgb(246,246,238));
            android.widget.ImageView logo = new android.widget.ImageView(this); logo.setImageResource(dark ? R.drawable.parano1d_logo_dark : R.drawable.parano1d_logo_light); logo.setImportantForAccessibility(android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO); int logoSize = (int)(164 * getResources().getDisplayMetrics().density); android.widget.LinearLayout.LayoutParams logoLayout = new android.widget.LinearLayout.LayoutParams(Math.round(logoSize * 1.6f),logoSize); logoLayout.bottomMargin = padding / 2; panel.addView(logo,logoLayout);
            android.widget.TextView title = new android.widget.TextView(this); title.setText(I18n.t("Parano1d")); title.setVisibility(android.view.View.GONE); /* the logo carries the wordmark */ title.setTypeface(android.graphics.Typeface.MONOSPACE, android.graphics.Typeface.BOLD); title.setTextSize(30); title.setTextColor(ink); title.setGravity(android.view.Gravity.CENTER); title.setMaxLines(1); title.setAutoSizeTextTypeUniformWithConfiguration(20, 30, 1, android.util.TypedValue.COMPLEX_UNIT_SP);
            android.widget.LinearLayout.LayoutParams titleLayout = new android.widget.LinearLayout.LayoutParams(-1, -2); titleLayout.bottomMargin = padding; panel.addView(title, titleLayout);
            android.widget.Button unlock = new android.widget.Button(this); unlock.setText(I18n.t("Unlock Parano1d")); unlock.setAllCaps(false); unlock.setTextColor(Color.rgb(7,18,13));
            android.graphics.drawable.GradientDrawable buttonShape = new android.graphics.drawable.GradientDrawable(); buttonShape.setColor(Color.rgb(0,255,128)); buttonShape.setCornerRadius(12 * getResources().getDisplayMetrics().density);
            unlock.setBackground(new android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x2807120d), buttonShape, null)); unlock.setMinHeight(Math.round(48 * getResources().getDisplayMetrics().density)); unlock.setPadding(padding, 0, padding, 0);
            unlock.setOnClickListener(v -> unlockInterface()); panel.addView(unlock);
            // iOS 182 unlock note, with Android's unlock method (the phone's screen lock).
            android.widget.TextView unlockNote = new android.widget.TextView(this); unlockNote.setText(I18n.t("Your phone's screen lock unlocks the wallet on this phone. It can't recover a lost wallet, so keep your recovery key safe."));
            unlockNote.setTextSize(13); unlockNote.setTextColor(Color.argb(190, Color.red(ink), Color.green(ink), Color.blue(ink))); unlockNote.setGravity(android.view.Gravity.CENTER); unlockNote.setLineSpacing(0, 1.2f);
            android.widget.LinearLayout.LayoutParams noteLayout = new android.widget.LinearLayout.LayoutParams(-1, -2); noteLayout.topMargin = padding; panel.addView(unlockNote, noteLayout);
            if (!AppLock.available(this)) { unlock.setEnabled(false); android.widget.Button setup = new android.widget.Button(this); setup.setText(I18n.t("Set up phone screen lock")); setup.setAllCaps(false); setup.setOnClickListener(v -> startActivity(new Intent(android.provider.Settings.ACTION_SECURITY_SETTINGS))); panel.addView(setup); }
            android.widget.ScrollView scroll = new android.widget.ScrollView(this); scroll.setFillViewport(true); scroll.setClipToPadding(false); scroll.addView(panel, new android.widget.ScrollView.LayoutParams(-1,-2));
            lockScreen = terminal ? TerminalLook.wrapLock(this, scroll, orange) : scroll; lockScreenLook = look; root.addView(lockScreen, new android.widget.FrameLayout.LayoutParams(-1,-1));
        }
        lockScreen.setVisibility(android.view.View.VISIBLE);
        if (lockCodeField != null) lockCodeField.setText("");
        applyCapturePolicy();
    }
    /** iOS AppLockView: "Welcome back.", the app PIN or password, the phone's screen lock as a second way in, and "Forgot app code?". */
    private android.view.View codeLockScreen(String kind, boolean secure, boolean dark) {
        float dp = getResources().getDisplayMetrics().density; int padding = (int) (28 * dp);
        int ink = dark ? Color.rgb(238,246,239) : Color.rgb(7,18,13), muted = Color.argb(190, Color.red(ink), Color.green(ink), Color.blue(ink));
        android.widget.LinearLayout panel = new android.widget.LinearLayout(this); panel.setOrientation(android.widget.LinearLayout.VERTICAL); panel.setGravity(android.view.Gravity.CENTER);
        panel.setPadding(padding, padding, padding, padding); panel.setBackgroundColor(dark ? Color.rgb(7,12,10) : Color.rgb(246,246,238));
        android.widget.ImageView logo = new android.widget.ImageView(this); logo.setImageResource(dark ? R.drawable.parano1d_logo_dark : R.drawable.parano1d_logo_light); logo.setImportantForAccessibility(android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        panel.addView(logo, new android.widget.LinearLayout.LayoutParams((int) (164 * dp), (int) (110 * dp)));
        android.widget.TextView title = new android.widget.TextView(this); title.setText(I18n.t("Welcome back.")); title.setTextSize(30); title.setTextColor(ink); title.setGravity(android.view.Gravity.CENTER); title.setTypeface(android.graphics.Typeface.SERIF);
        panel.addView(title, new android.widget.LinearLayout.LayoutParams(-1, -2));
        android.widget.TextView line = new android.widget.TextView(this); line.setText(I18n.t("Enter your " + AppCode.label(kind).toLowerCase(java.util.Locale.ROOT) + ".")); line.setTextSize(15); line.setTextColor(muted); line.setGravity(android.view.Gravity.CENTER);
        android.widget.LinearLayout.LayoutParams lineLayout = new android.widget.LinearLayout.LayoutParams(-1, -2); lineLayout.bottomMargin = (int) (18 * dp); panel.addView(line, lineLayout);
        android.widget.EditText code = new android.widget.EditText(this); code.setId(R.id.lock_code); lockCodeField = code;
        int digits = AppCode.digits(kind);
        code.setInputType(digits > 0 ? android.text.InputType.TYPE_CLASS_NUMBER | android.text.InputType.TYPE_NUMBER_VARIATION_PASSWORD : android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        code.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(digits > 0 ? digits : 128)});
        code.setGravity(android.view.Gravity.CENTER); code.setTextSize(digits > 0 ? 28 : 18); code.setTextColor(ink); code.setHint(I18n.t(digits > 0 ? "•".repeat(digits) : "Password")); code.setHintTextColor(Color.argb(90, Color.red(ink), Color.green(ink), Color.blue(ink)));
        code.setContentDescription(I18n.t(AppCode.label(kind))); code.setImportantForAutofill(android.view.View.IMPORTANT_FOR_AUTOFILL_NO);
        panel.addView(code, new android.widget.LinearLayout.LayoutParams(-1, -2));
        android.widget.TextView error = new android.widget.TextView(this); error.setTextColor(Color.rgb(255,155,54)); error.setTextSize(14); error.setGravity(android.view.Gravity.CENTER); error.setVisibility(android.view.View.GONE);
        panel.addView(error, new android.widget.LinearLayout.LayoutParams(-1, -2));
        android.widget.Button unlock = new android.widget.Button(this); unlock.setText(I18n.t("Unlock wallet")); unlock.setAllCaps(false); unlock.setTextColor(Color.rgb(7,18,13));
        android.graphics.drawable.GradientDrawable shape = new android.graphics.drawable.GradientDrawable(); shape.setColor(Color.rgb(0,255,128)); shape.setCornerRadius(12 * dp);
        unlock.setBackground(new android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x2807120d), shape, null)); unlock.setMinHeight((int) (48 * dp));
        android.widget.LinearLayout.LayoutParams unlockLayout = new android.widget.LinearLayout.LayoutParams(-1, -2); unlockLayout.topMargin = (int) (16 * dp); panel.addView(unlock, unlockLayout);
        Runnable submit = () -> {
            String entered = code.getText().toString(); code.setText("");
            if (entered.isEmpty() || digits > 0 && entered.length() != digits) return;
            unlock.setEnabled(false); unlock.setText(I18n.t("Unlocking…")); error.setVisibility(android.view.View.GONE);
            new Thread(() -> {
                String problem = null;
                try { AppCode.verify(this, entered, this::eraseLocalWalletKey); } catch (Exception wrong) { problem = wrong.getMessage(); }
                if (problem == null && store != null) problem = openVaultWithCode(entered);
                final String shown = problem;
                runOnUiThread(() -> {
                    unlock.setEnabled(true); unlock.setText(I18n.t("Unlock wallet"));
                    if (shown == null) { appLock.opened(); openInterface(); offerDeviceWrap(); return; }
                    error.setText(I18n.t(shown)); error.setVisibility(android.view.View.VISIBLE); error.announceForAccessibility(I18n.t(shown));
                    if (!new File(getFilesDir(), "identity.pmc").isFile() || data != null && !data.has("seed_hex")) { appLock.opened(); openInterface(); }
                });
            }, "parano1d-app-code").start();
        };
        unlock.setOnClickListener(v -> submit.run());
        code.setOnEditorActionListener((v, action, event) -> { submit.run(); return true; });
        if (digits > 0) code.addTextChangedListener(new android.text.TextWatcher() {
            public void beforeTextChanged(CharSequence t, int a, int b, int c) { }
            public void onTextChanged(CharSequence t, int a, int b, int c) { }
            public void afterTextChanged(android.text.Editable t) { if (t.length() == digits) submit.run(); }
        });
        if (secure) {
            android.widget.Button device = new android.widget.Button(this, null, android.R.attr.borderlessButtonStyle); device.setText(I18n.t("Use phone screen lock")); device.setAllCaps(false); device.setTextColor(ink);
            device.setOnClickListener(v -> { code.setText(""); unlockInterface(); }); panel.addView(device, new android.widget.LinearLayout.LayoutParams(-1, -2));
        }
        android.widget.Button forgot = new android.widget.Button(this, null, android.R.attr.borderlessButtonStyle); forgot.setText(I18n.t("Forgot app code?")); forgot.setAllCaps(false); forgot.setTextSize(13); forgot.setTextColor(muted);
        forgot.setOnClickListener(v -> {
            code.setText("");
            if (!AppLock.available(this)) { error.setText(I18n.t("Set a phone screen lock first, then reset the app code with it. Or restore with your master key.")); error.setVisibility(android.view.View.VISIBLE); return; }
            // Build 170: the vault opens without the app code only through the screen-lock key. Without that key, only
            // removing this phone's copy and restoring from paper is left (Forgot, as for the key passphrase).
            if (store != null && store.vaultInUse() && !store.deviceWrapped()) { forgotPassphrase(error); return; }
            appLock.confirm("Reset app code", () -> { AppCode.reset(this); try { if (store != null) store.dropCodeWrap(); } catch (Exception kept) { } lockScreenCode = "x"; openInterface(); publishViewSoon(); }, () -> { });
        });
        panel.addView(forgot, new android.widget.LinearLayout.LayoutParams(-1, -2));
        android.widget.TextView note = new android.widget.TextView(this); note.setText(I18n.t("Your app code unlocks the wallet on this phone. It can't recover a lost wallet, so keep your recovery key safe."));
        note.setTextSize(13); note.setTextColor(muted); note.setGravity(android.view.Gravity.CENTER); note.setLineSpacing(0, 1.2f);
        android.widget.LinearLayout.LayoutParams noteLayout = new android.widget.LinearLayout.LayoutParams(-1, -2); noteLayout.topMargin = (int) (16 * dp); panel.addView(note, noteLayout);
        android.widget.ScrollView scroll = new android.widget.ScrollView(this); scroll.setFillViewport(true); scroll.addView(panel, new android.widget.ScrollView.LayoutParams(-1, -2));
        return scroll;
    }
    private void publishViewSoon() { chatWorker.execute(() -> { try { if (data != null) publishView(); } catch (Exception ignored) { } }); }
    /**
     * iOS "Erase local wallet key after 10 wrong app-code entries": removes every wallet key from this phone (the
     * first wallet's key, which also holds the chat identity, and any separate keys). Contacts and message history
     * stay; restoring the same master key brings the same address and chat identity back. Funds stay on-chain.
     */
    private void eraseLocalWalletKey() throws Exception {
        synchronized (MainActivity.class) {
            // At the lock screen nothing has loaded the wallet yet: load it so the erase really removes the keys.
            // The keys are removed before the fields are set up, so no delivery service is started for a wallet being erased.
            boolean loadedHere = data == null;
            JSONObject target;
            // A sealed record can't be opened without its passphrase: it is removed whole.
            try { target = loadedHere ? store.read() : data; } catch (SecureStore.NeedsPassphrase | SecureStore.NeedsUnlock sealed) { store.eraseSealed(); target = new JSONObject(); }
            for (String key : new String[]{"seed_hex", "wallets", "selected_root", "default_root", "pending_review", "pending_asset_review", "stakes", "invite", "profile", "wallet_name", "gift_cards", "alert_details", "saved_balances", "other_balances"}) target.remove(key);
            WalletLinkHub.forgetAll(target); // every website link ends with the key (nothing is sent: its keys go too)
            AssetSend.forget(); // and any token or NFT review waiting for approval
            if (loadedHere) { data = target; initializeFields(); }
            data.put("chain", new JSONObject()).put("key_erased_ms", System.currentTimeMillis());
            try { saveUserVpn(null); } catch (Exception ignored) { } // the VPN's private key goes with the wallet keys
            clearWalletCaches();
            store.save(data);
            getSharedPreferences("gift_numbers", MODE_PRIVATE).edit().clear().apply(); // gift card numbers belong to the erased wallet
        }
        // Whoever triggered the erase must not keep control of the owner's mining computers: unpair them all here
        // (the rigs keep mining; the owner pairs again) and turn every car option back off.
        Mining.removeAll(application);
        HomeWidgets.clear(application);
        VoiceControls.save(application, VoiceControls.apply(VoiceControls.current(application), new org.json.JSONObject()
            .put(VoiceControls.MINING_STATUS, false).put(VoiceControls.MINING_STOP, false).put(VoiceControls.MINING_START_STOP, false).put(VoiceControls.CONFIRM, true).put(VoiceControls.CHAT_READ, false).put(VoiceControls.CHAT_SEND, false)));
        NodeSyncJob.schedule(application, false);
        if (DeliveryService.isRunning()) application.stopService(new Intent(application, DeliveryService.class));
    }
    private void handleContactIntent(Intent intent) {
        if (appLock.needsUnlock() || !pageReady) return;
        if (intent.getBooleanExtra("open_mining", false)) { intent.removeExtra("open_mining"); web.evaluateJavascript("window.parano1dOpenMining?.()", null); }
        String destination = intent.getStringExtra("open_chat");
        String sendAmount = intent.getStringExtra("send_amount");
        if (destination != null && destination.matches("d:[0-9a-f]{64}") && sendAmount != null && sendAmount.matches("\\d+(\\.\\d{1,6})?")) { web.evaluateJavascript("window.parano1dOpenSend(" + JSONObject.quote(destination) + "," + JSONObject.quote(sendAmount) + ")", null); intent.removeExtra("open_chat"); intent.removeExtra("send_amount"); }
        else if (destination != null && destination.matches("d:[0-9a-f]{64}")) { web.evaluateJavascript("window.paramo1dOpenChat(" + JSONObject.quote(destination) + ")", null); intent.removeExtra("open_chat"); }
        Uri uri = intent.getData();
        // Payment links (iOS 181): paramo1d://pay?to=<o1 address>&amount=<NOID>. They only fill in Send; the person
        // still reviews and approves with their PIN. Held while locked (this method waits for unlock). Bad links are ignored.
        if (uri != null && "paramo1d".equals(uri.getScheme()) && "pay".equals(uri.getHost())) {
            intent.setData(null);
            try {
                String to = uri.toString().length() <= 300 ? uri.getQueryParameter("to") : null;
                String amount = uri.getQueryParameter("amount");
                boolean validTo = to != null && to.matches("o1[0-9a-z]{20,126}");
                boolean validAmount = amount == null || amount.isEmpty() || amount.length() <= 24 && amount.matches("\\d+(\\.\\d{1,6})?") && new java.math.BigDecimal(amount).signum() > 0;
                if (validTo && validAmount) web.evaluateJavascript("window.parano1dOpenPay?.(" + JSONObject.quote(to) + "," + JSONObject.quote(amount == null ? "" : amount) + ")", null);
            } catch (Exception ignoredBadLink) { }
            return;
        }
        // Gift card links (the design notes): https://parano1dworld.com/gift/<design>#… (app link) and
        // paramo1d://claim?… open the Claim screen prefilled. Only the text goes to the page, which checks it again; the
        // card is still claimed by a reviewed, approved payment. Held while locked. Anything else is ignored.
        // Wallet Link (internal edition): https://parano1dworld.com/walletlink#p1wc1… from a website's "Open the app"
        // or the camera. It only opens the Link screen with the 6-digit code; nothing is sent until the person taps Link.
        if (WALLET_LINK && uri != null && "https".equals(uri.getScheme()) && WalletLink.linkHost(uri.getHost()) && "/walletlink".equals(uri.getPath())) {
            intent.setData(null);
            if (WalletLink.parse(uri.toString()) != null) web.evaluateJavascript("window.parano1dOpenWalletLink?.(" + JSONObject.quote(uri.toString()) + ")", null);
            return;
        }
        String giftLink = giftLinkFrom(uri);
        if (giftLink != null) { intent.setData(null); web.evaluateJavascript("window.parano1dOpenClaim?.(" + JSONObject.quote(giftLink) + ")", null); return; }
        // Mining pairing (iOS 185): paramo1d://mining/pair/CODE, or the rig dashboard's QR https://parano1dworld.com/mining/pair/CODE
        // opened from the camera. It only opens the pairing screen; pairing still asks for the screen lock. Held while locked.
        if (uri != null && ("paramo1d".equals(uri.getScheme()) && "mining".equals(uri.getHost()) || "https".equals(uri.getScheme()) && uri.getHost() != null && uri.getHost().matches("(www\\.)?parano1dworld\\.com"))) {
            intent.setData(null);
            String code = Mining.parseCode(uri.toString());
            if (code != null) web.evaluateJavascript("window.parano1dOpenMiningPair?.(" + JSONObject.quote(code) + ")", null);
            return;
        }
        if (uri != null && "paramo1d".equals(uri.getScheme()) && "contact".equals(uri.getHost())) {
            web.evaluateJavascript("window.paramo1dOpenContact(" + JSONObject.quote(uri.toString()) + ")", null); intent.setData(null);
        }
    }
    static String giftLinkFrom(Uri uri) {
        if (uri == null) return null;
        String text = uri.toString();
        if (text.length() > 1500) return null;
        if ("paramo1d".equals(uri.getScheme()) && "claim".equals(uri.getHost())) {
            String query = uri.getEncodedQuery();
            return query != null && query.matches("[A-Za-z0-9_=&%.~-]+") ? "paramo1d://claim?" + query : null;
        }
        if ("https".equals(uri.getScheme()) && uri.getHost() != null && uri.getHost().matches("(www\\.)?parano1dworld\\.com")
                && uri.getPath() != null && uri.getPath().matches("/gift/[a-z]{3,12}/?")) {
            String fragment = uri.getEncodedFragment();
            return fragment != null && fragment.matches("[A-Za-z0-9_=&%.~-]+") ? "https://parano1dworld.com" + uri.getPath() + "#" + fragment : null;
        }
        return null;
    }
    /** Mining ops (iOS 185 MiningView), run on miningWorker. Pair, Start and Stop ask for the phone's screen lock first. */
    private void mining(String id, JSONObject request, boolean tunnel, String address) {
        try {
            Mining.Tunnel route = tunnel ? MainActivity::miningTunnel : null;
            String op = request.getString("op");
            switch (op) {
                case "mining_list": reply(id, success(new JSONObject().put("rigs", Mining.list(this)).put("addresses", new JSONArray().put(address)))); return;
                case "mining_parse": {
                    String code = Mining.parseCode(request.optString("text"));
                    if (code == null) throw new Exception("Enter the 12-character code shown under the rig's pairing QR.");
                    reply(id, success(new JSONObject().put("code", code).put("display", Mining.display(code)))); return;
                }
                case "mining_status": reply(id, success(miningStatus(request.getString("id"), route))); return;
                case "mining_rename": Mining.rename(this, request.getString("id"), request.optString("label")); reply(id, success(new JSONObject().put("rigs", Mining.list(this)))); return;
                case "mining_remove": Mining.remove(this, request.getString("id")); reply(id, success(new JSONObject().put("rigs", Mining.list(this)))); return;
                case "mining_order": Mining.reorder(this, request.optJSONArray("ids")); reply(id, success(new JSONObject().put("rigs", Mining.list(this)))); return;
                case "mining_pair": {
                    String code = Mining.parseCode(request.getString("code"));
                    if (code == null) throw new Exception("Enter the 12-character code shown under the rig's pairing QR.");
                    confirmUser("Pair a mining computer");
                    JSONObject pairing;
                    try { pairing = Mining.pair(this, code, request.optString("label"), route); }
                    catch (Mining.Failure failure) {
                        if (failure.phoneControlOff()) throw new Exception("Phone control is off on that computer. Turn on Allow control from a phone in its mining dashboard, then show a new pairing QR.");
                        throw new Exception(failure.offline ? "The rig, its companion or the tunnel is offline. Try again when the computer is on." : failure.getMessage());
                    }
                    reply(id, success(new JSONObject().put("rigs", Mining.list(this)).put("id", pairing.getString("id")).put("status", miningStatus(pairing.getString("id"), route)))); return;
                }
                case "mining_command": {
                    String cmd = request.getString("cmd");
                    if (!(cmd.equals("start") || cmd.equals("stop"))) throw new Exception("Unknown mining command.");
                    JSONObject rig = Mining.find(this, request.getString("id"));
                    // Settings › Voice & car › "Fingerprint or screen lock for Start and Stop" (on by default).
                    if (VoiceControls.confirmStartStop(this)) confirmUser((cmd.equals("stop") ? "Stop mining on " : "Start mining on ") + rig.optString("label", "your computer"));
                    try { Mining.command(this, rig.getString("id"), cmd, route); if (cmd.equals("stop")) MiningAlerts.noteStopRequested(this, rig.getString("id")); }
                    catch (Mining.Failure failure) {
                        if (failure.phoneControlOff()) { reply(id, success(new JSONObject().put("id", rig.getString("id")).put("received", System.currentTimeMillis()).put("phone_control_off", true))); return; }
                        reply(id, success(new JSONObject().put("error", failure.offline ? "The rig is offline. Nothing was changed." : failure.getMessage()).put("revoked", failure.status == 401))); return;
                    }
                    Thread.sleep(800);
                    reply(id, success(miningStatus(rig.getString("id"), route))); return;
                }
                case "mining_tune": {
                    // iOS 202 Controls card: GPU power, temperature limit, safety stop, CPU threads. Only the changed
                    // fields, as strings, after a fresh approval. Payout, pool and miner programs stay rig-only.
                    JSONObject rig = Mining.find(this, request.getString("id"));
                    JSONObject changes = request.optJSONObject("changes");
                    if (changes == null || changes.length() == 0) throw new Exception("Nothing changed.");
                    confirmUser("Change mining settings on " + rig.optString("label", "your computer"));
                    JSONObject answer;
                    try { answer = Mining.tune(this, rig.getString("id"), changes, route); }
                    catch (Mining.Failure failure) {
                        if (failure.phoneControlOff()) { reply(id, success(new JSONObject().put("id", rig.getString("id")).put("received", System.currentTimeMillis()).put("phone_control_off", true))); return; }
                        reply(id, success(new JSONObject().put("error", failure.offline ? "The rig is offline. Nothing was changed." : failure.getMessage()).put("revoked", failure.status == 401))); return;
                    }
                    String applied = answer.optString("applied", "saved");
                    Thread.sleep(800);
                    reply(id, success(miningStatus(rig.getString("id"), route).put("applied", applied.length() > 80 ? "saved" : applied))); return;
                }
                case "mining_alerts": reply(id, success(MiningAlerts.state(this))); return;
                case "mining_voice": reply(id, success(VoiceControls.state(this).put("paranoid", data != null && data.optBoolean("paranoid_mode")))); return;
                case "mining_voice_set": {
                    // Secure by default: turning a car option on, or the Start/Stop approval off, needs a fresh approval.
                    JSONObject current = VoiceControls.current(this);
                    if (VoiceControls.turnsChatOn(request) && data != null && data.optBoolean("paranoid_mode")) throw new Exception("Car messages are off in Parano1d mode, because Android Auto handles speech and text through Google.");
                    if (VoiceControls.loosens(current, request)) confirmUser("Change Voice & car settings");
                    VoiceControls.save(this, VoiceControls.apply(current, request));
                    reply(id, success(VoiceControls.state(this).put("paranoid", data != null && data.optBoolean("paranoid_mode")))); return;
                }
                case "mining_alerts_set": {
                    // Turning an alert on needs notification permission (Android 13+). If it's refused, nothing is saved.
                    if (MiningAlerts.turnsSomethingOn(request) && !MiningAlerts.notificationsAllowed(this) && !askNotificationPermissionAndWait())
                        throw new Exception("Allow notifications in Android settings to receive mining alerts.");
                    MiningAlerts.set(this, request);
                    MiningAlerts.setBackgroundBlocked(this, offline() || routeOn());
                    MiningAlerts.reschedule(this);
                    // Record where each computer stands now, so turning an alert on never fires on old events.
                    if (MiningAlerts.turnsSomethingOn(request) && !offline()) { JSONArray rigs = Mining.list(this); for (int i = 0; i < rigs.length(); i++) miningStatus(rigs.getJSONObject(i).getString("id"), route); }
                    reply(id, success(MiningAlerts.state(this))); return;
                }
                default: throw new Exception("Unknown mining request.");
            }
        } catch (Exception failed) { reply(id, failure(failed)); }
    }
    /** Asks for POST_NOTIFICATIONS (Android 13+) and waits for the answer on this worker thread. */
    private boolean askNotificationPermissionAndWait() throws Exception {
        if (MiningAlerts.notificationsAllowed(this)) return true;
        if (android.os.Build.VERSION.SDK_INT < 33 || checkSelfPermission("android.permission.POST_NOTIFICATIONS") == android.content.pm.PackageManager.PERMISSION_GRANTED) return MiningAlerts.notificationsAllowed(this);
        final java.util.concurrent.CountDownLatch done = new java.util.concurrent.CountDownLatch(1);
        notificationAnswer = done;
        runOnUiThread(() -> { if (isFinishing() || isDestroyed()) { done.countDown(); return; } requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 64); });
        done.await(120, java.util.concurrent.TimeUnit.SECONDS);
        notificationAnswer = null;
        return MiningAlerts.notificationsAllowed(this);
    }
    private volatile java.util.concurrent.CountDownLatch notificationAnswer;
    /** Mining alerts while the app is open (unlocked): every paired computer about once a minute, even off the Mining tab. */
    private final Runnable miningTick = new Runnable() {
        @Override public void run() {
            nodeTimer.removeCallbacks(this);
            if (!visible) return;
            nodeTimer.postDelayed(this, 20_000);
            if (appLock == null || appLock.needsUnlock() || data == null || offline() || !MiningAlerts.anyOn(application)) return;
            final boolean tunnel = routeOn();
            try { miningWorker.execute(() -> {
                Mining.Tunnel route = tunnel ? MainActivity::miningTunnel : null;
                JSONArray rigs = Mining.list(application);
                for (int i = 0; i < rigs.length(); i++) {
                    String rigId = rigs.optJSONObject(i) == null ? "" : rigs.optJSONObject(i).optString("id");
                    if (rigId.isEmpty() || !MiningAlerts.due(application, rigId)) continue;
                    try { miningStatus(rigId, route); } catch (Exception ignored) { }
                }
            }); } catch (java.util.concurrent.RejectedExecutionException busy) { /* next tick */ }
        }
    };
    /** The rig's status, or the reason it couldn't be read; never throws for a rig problem so each card can show its own state. */
    private JSONObject miningStatus(String rigId, Mining.Tunnel route) throws Exception {
        JSONObject out = new JSONObject().put("id", rigId).put("received", System.currentTimeMillis());
        JSONObject rig = null; try { rig = Mining.find(this, rigId); } catch (Exception ignored) { }
        try { JSONObject status = Mining.command(this, rigId, "status", route); out.put("status", status); MiningAlerts.observe(this, rig, status); }
        catch (Mining.Failure failure) {
            if (failure.offline) MiningAlerts.observeOffline(this, rig); // two misses in a row count as offline
            if (failure.phoneControlOff()) { HomeWidgets.rig(this, rig, null, "Phone control off"); return out.put("phone_control_off", true); } // not offline, never unpaired
            out.put("revoked", failure.status == 401);
            out.put("error", failure.offline ? "The rig, its companion or the tunnel is offline. Mining, if running, continues on the rig." : failure.getMessage());
        }
        return out;
    }
    private static JSONObject miningTunnel(String url, String body, JSONObject headers) throws Exception {
        return tunnelCore(new JSONObject().put("op", "request").put("url", url).put("method", "POST").put("body", body).put("headers", headers));
    }
    /** Blocks this mining worker until the person confirms with the phone's screen lock (no-op on a phone without one). */
    /**
     * A fresh approval for sends, secrets and wallet changes, like iOS: the fingerprint or phone screen lock when
     * that unlock is turned on, otherwise the app PIN or password (wrong entries count toward the same limit).
     */
    private static volatile boolean largeHoldCancelled;
    /** iOS 230 (off by default, Settings › Wallet › Large payments): after the approval, a payment whose amount plus fee
     *  is at or above the threshold waits 10 s with Cancel. Nothing is signed until the wait ends; locking cancels it. */
    private void largePaymentPause(JSONObject review) throws Exception {
        if (review == null) return;
        JSONObject prefs = data.optJSONObject("prefs") == null ? new JSONObject() : data.getJSONObject("prefs");
        if (!ChainPolicy.largePaymentApplies(prefs.optBoolean("large_payments"), prefs.optString("large_payments_threshold", ChainPolicy.LARGE_PAYMENT_DEFAULT), review.optString("total"))) return;
        largeHoldCancelled = false;
        final String show = "window.parano1dLargeHold?.(" + ChainPolicy.LARGE_PAYMENT_PAUSE_SECONDS + "," + JSONObject.quote(review.optString("amount")) + "," + JSONObject.quote(review.optString("to")) + ")";
        runOnUiThread(() -> { if (!isDestroyed() && pageReady) web.evaluateJavascript(show, null); });
        long end = android.os.SystemClock.elapsedRealtime() + ChainPolicy.LARGE_PAYMENT_PAUSE_SECONDS * 1000L;
        try {
            while (android.os.SystemClock.elapsedRealtime() < end) {
                if (largeHoldCancelled || appLock.needsUnlock()) throw new Exception("Payment cancelled. Nothing was signed.");
                Thread.sleep(200);
            }
        } finally { runOnUiThread(() -> { if (!isDestroyed() && pageReady) web.evaluateJavascript("window.parano1dLargeHold?.(0)", null); }); }
    }
    /** Offline mode on or off. `automatic` marks a change made because the phone lost or regained its internet path
     *  (iOS 44/48 #44, #50); a mode the person set themselves is never changed automatically. */
    private void setOffline(boolean on, boolean automatic) throws Exception {
        data.put("offline_mode", on).put("offline_auto", on && automatic); store.save(data);
        try { chatWorker.execute(MainActivity::saveBackgroundWatch); } catch (RuntimeException busy) { }
        if (on) { connectionGeneration++; data.put("connection", new JSONObject().put("online", false)); pauseNode(); NodeSyncJob.schedule(application, false); }
        else { reloadRoom(true); nextNodeAttempt = 0; nextInboxAttempt = 0; JSONObject prefs = data.optJSONObject("prefs"); NodeSyncJob.schedule(application, (prefs == null || prefs.optBoolean("background_node", true)) && data.has("seed_hex")); runOnUiThread(() -> { nodeTimer.removeCallbacks(nodeTick); nodeTimer.postDelayed(nodeTick, 500); }); }
    }
    /** iOS 48 #50: Offline mode turns on after 2 s with no internet path and off 1 s after Wi-Fi or cellular returns,
     *  checked again whenever the app comes to the front. Only a mode this phone set automatically is turned off. */
    private android.net.ConnectivityManager.NetworkCallback reachWatch;
    private static volatile long networkChangedAt; private static int quietFailures;
    private final Runnable reachCheck = () -> { try { chatWorker.execute(() -> { try { applyReach(); } catch (Exception ignored) { } }); } catch (RuntimeException busy) { } };
    private boolean internetPath() {
        try {
            android.net.ConnectivityManager cm = getSystemService(android.net.ConnectivityManager.class);
            android.net.Network network = cm == null ? null : cm.getActiveNetwork();
            android.net.NetworkCapabilities caps = network == null ? null : cm.getNetworkCapabilities(network);
            return caps != null && caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET);
        } catch (Exception unknown) { return true; } // unknown never turns Offline mode on
    }
    private void applyReach() throws Exception {
        if (data == null || isDestroyed()) return;
        boolean online = internetPath(), on = data.optBoolean("offline_mode"), automatic = data.optBoolean("offline_auto");
        if (!online && !on) { setOffline(true, true); publishView(); }
        else if (online && on && automatic && !coldSignerMode()) { setOffline(false, false); publishView(); }
        if (coldSignerMode()) publishView(); // the cold screen's warning follows the network at once
    }
    private void scheduleReach(long delayMs) { nodeTimer.removeCallbacks(reachCheck); nodeTimer.postDelayed(reachCheck, delayMs); }
    private void watchReach() {
        if (reachWatch != null) return;
        try {
            reachWatch = new android.net.ConnectivityManager.NetworkCallback() {
                @Override public void onAvailable(android.net.Network network) { networkChangedAt = System.currentTimeMillis(); scheduleReach(1000); }
                @Override public void onLost(android.net.Network network) { networkChangedAt = System.currentTimeMillis(); scheduleReach(2000); }
            };
            getSystemService(android.net.ConnectivityManager.class).registerDefaultNetworkCallback(reachWatch);
        } catch (Exception unavailable) { reachWatch = null; }
    }
    /** Every fresh approval; with "Ask before every approval" (iOS 69) the key passphrase is asked after it too. */
    private void confirmUser(String title) throws Exception {
        confirmUserOnly(title);
        if (passphraseEveryApproval() && !title.startsWith("Set a key passphrase")) confirmPassphrase(title);
    }
    static boolean passphraseEveryApproval() {
        return store != null && store.sealed() && !coldSignerMode() && data != null && data.optJSONObject("prefs") != null && data.optJSONObject("prefs").optBoolean("passphrase_every_approval");
    }
    /**
     * iOS 91/289 (13 Dec, Move or sync failed right after Face ID): straight after the fingerprint or phone-PIN prompt
     * closes, the app's window can take a moment to be in front and focused again. The next prompt waits up to 3 s for
     * that, instead of opening behind the closing prompt or failing; after 3 s it goes ahead as before.
     */
    private void awaitForeground() {
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) return; // never block the main thread
        long until = android.os.SystemClock.elapsedRealtime() + 3000;
        while (android.os.SystemClock.elapsedRealtime() < until && !(visible && hasWindowFocus() && (appLock == null || !appLock.authenticating()))) {
            try { Thread.sleep(50); } catch (InterruptedException stop) { Thread.currentThread().interrupt(); return; }
        }
    }
    /** iOS 69: the passphrase, typed into a password field, is checked against the sealed record before the action runs. */
    private void confirmPassphrase(String title) throws Exception {
        for (int attempt = 0; attempt < 3; attempt++) {
            awaitForeground();
            final java.util.concurrent.CountDownLatch done = new java.util.concurrent.CountDownLatch(1);
            final String[] typed = { null };
            final String problem = attempt == 0 ? null : "Wrong key passphrase. Try again.";
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) { done.countDown(); return; }
                int pad = (int) (20 * getResources().getDisplayMetrics().density);
                android.widget.LinearLayout box = new android.widget.LinearLayout(this); box.setOrientation(android.widget.LinearLayout.VERTICAL); box.setPadding(pad, pad / 2, pad, 0);
                android.widget.TextView note = new android.widget.TextView(this); note.setText(I18n.t(problem != null ? problem : title.startsWith("Send a transfer a website") ? "A website asked for this transfer. Enter your key passphrase to approve it." : title.startsWith("Move or sync devices") || title.startsWith("Save an encrypted backup file") ? "Sending your wallets needs your key passphrase. It isn't sent; set one on the other device too." : "You asked for your key passphrase before every approval."));
                android.widget.EditText field = new android.widget.EditText(this);
                field.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
                field.setHint(I18n.t("Key passphrase")); field.setImportantForAutofill(android.view.View.IMPORTANT_FOR_AUTOFILL_NO);
                box.addView(note); box.addView(field);
                new android.app.AlertDialog.Builder(this).setTitle(I18n.t(title)).setView(box).setCancelable(false)
                    .setPositiveButton(I18n.t("Confirm"), (d, w) -> { typed[0] = field.getText().toString(); field.setText(""); done.countDown(); })
                    .setNegativeButton(I18n.t("Cancel"), (d, w) -> done.countDown()).show();
            });
            if (!done.await(3, TimeUnit.MINUTES) || typed[0] == null || typed[0].isEmpty()) throw new Exception("Not confirmed. Nothing was changed.");
            try { store.verifyPassphrase(typed[0]); return; } catch (Exception wrong) { /* ask again */ }
        }
        throw new Exception("Wrong key passphrase. Nothing was changed.");
    }
    private void confirmUserOnly(String title) throws Exception {
        // iOS 208: every in-app approval uses the app's own sheet (the lock screen's code field, plus the fingerprint
        // when it's on). The phone's own screen-lock credential is used only when no app code is set.
        awaitForeground();
        if (AppCode.isSet(this)) { confirmWithCode(title); return; }
        if (!AppLock.available(this)) return;
        final java.util.concurrent.CountDownLatch done = new java.util.concurrent.CountDownLatch(1);
        final boolean[] approved = { false };
        runOnUiThread(() -> {
            if (isFinishing() || isDestroyed() || appLock.needsUnlock()) { done.countDown(); return; }
            appLock.confirm(title, () -> { approved[0] = true; openInterface(); done.countDown(); },
                () -> { if (appLock.needsUnlock()) showLockScreen(); else openInterface(); done.countDown(); });
        });
        if (!done.await(3, TimeUnit.MINUTES) || !approved[0]) throw new Exception("Not confirmed. Nothing was changed.");
    }
    private android.view.View approvalOverlay; private Runnable approvalCancel;
    /** Closes an open approval sheet (the app locked, Back, or Cancel); the waiting operation is not approved. */
    private void closeApprovalSheet() { Runnable cancel = approvalCancel; if (cancel != null) cancel.run(); }
    static boolean strongBiometric(android.content.Context context) {
        if (android.os.Build.VERSION.SDK_INT < 30) return false;
        android.hardware.biometrics.BiometricManager manager = context.getSystemService(android.hardware.biometrics.BiometricManager.class);
        return manager != null && manager.canAuthenticate(android.hardware.biometrics.BiometricManager.Authenticators.BIOMETRIC_STRONG) == android.hardware.biometrics.BiometricManager.BIOMETRIC_SUCCESS;
    }
    /**
     * The app-designed approval sheet (iOS 208): what is being approved, the lock screen's code field (a full PIN
     * continues by itself), "Use fingerprint" when the phone unlock is on (fingerprint or face only, no phone-PIN
     * fallback), and Cancel. Drawn inside the app's own window over everything (no separate system window), kept out of
     * screenshots while open. Wrong entries count toward the same limit as the lock screen. It closes when the app locks.
     */
    private void confirmWithCode(String title) throws Exception {
        final java.util.concurrent.CountDownLatch done = new java.util.concurrent.CountDownLatch(1);
        final boolean[] approved = { false };
        final String kind = AppCode.kind(this); final int digits = AppCode.digits(kind);
        final boolean fingerprint = AppLock.enabled(this) && strongBiometric(this);
        runOnUiThread(() -> {
            if (isFinishing() || isDestroyed() || root == null || appLock.needsUnlock()) { done.countDown(); return; }
            closeApprovalSheet();
            float dp = getResources().getDisplayMetrics().density; int pad = (int) (24 * dp);
            String theme = getSharedPreferences("interface", MODE_PRIVATE).getString("theme", "system");
            boolean dark = theme.equals("terminal") || theme.equals("dark") || theme.equals("system") && (getResources().getConfiguration().uiMode & android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES;
            boolean orange = getSharedPreferences("interface", MODE_PRIVATE).getBoolean("orange", false);
            int ink = dark ? Color.rgb(238,246,239) : Color.rgb(7,18,13), muted = Color.argb(190, Color.red(ink), Color.green(ink), Color.blue(ink));
            int accent = orange ? Color.rgb(255,155,54) : Color.rgb(0,255,128);
            android.widget.FrameLayout scrim = new android.widget.FrameLayout(this); scrim.setBackgroundColor(Color.argb(150, 0, 0, 0));
            scrim.setClickable(true); scrim.setFocusable(true); // nothing behind the sheet can be tapped while it's open
            android.widget.LinearLayout panel = new android.widget.LinearLayout(this); panel.setOrientation(android.widget.LinearLayout.VERTICAL); panel.setPadding(pad, pad, pad, pad); panel.setClickable(true);
            android.graphics.drawable.GradientDrawable sheet = new android.graphics.drawable.GradientDrawable(); sheet.setColor(dark ? Color.rgb(12,19,17) : Color.rgb(250,250,244));
            sheet.setCornerRadii(new float[]{22 * dp, 22 * dp, 22 * dp, 22 * dp, 0, 0, 0, 0}); sheet.setStroke((int) Math.max(1, dp), Color.argb(60, Color.red(accent), Color.green(accent), Color.blue(accent))); panel.setBackground(sheet);
            android.widget.TextView eyebrow = new android.widget.TextView(this); eyebrow.setText(I18n.t("APPROVE")); eyebrow.setTextSize(12); eyebrow.setLetterSpacing(0.12f); eyebrow.setTextColor(accent); eyebrow.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
            panel.addView(eyebrow, new android.widget.LinearLayout.LayoutParams(-1, -2));
            android.widget.TextView heading = new android.widget.TextView(this); heading.setText(I18n.t(title)); heading.setTextSize(22); heading.setTextColor(ink); heading.setTypeface(android.graphics.Typeface.SERIF);
            android.widget.LinearLayout.LayoutParams headingLayout = new android.widget.LinearLayout.LayoutParams(-1, -2); headingLayout.topMargin = (int) (6 * dp); panel.addView(heading, headingLayout);
            android.widget.TextView line = new android.widget.TextView(this); line.setText(I18n.t("Enter your " + AppCode.label(kind).toLowerCase(java.util.Locale.ROOT) + " to confirm.")); line.setTextSize(15); line.setTextColor(muted);
            android.widget.LinearLayout.LayoutParams lineLayout = new android.widget.LinearLayout.LayoutParams(-1, -2); lineLayout.topMargin = (int) (4 * dp); lineLayout.bottomMargin = (int) (14 * dp); panel.addView(line, lineLayout);
            android.widget.EditText code = new android.widget.EditText(this);
            code.setInputType(digits > 0 ? android.text.InputType.TYPE_CLASS_NUMBER | android.text.InputType.TYPE_NUMBER_VARIATION_PASSWORD : android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
            code.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(digits > 0 ? digits : 128)});
            code.setGravity(android.view.Gravity.CENTER); code.setTextSize(digits > 0 ? 28 : 18); code.setTextColor(ink); code.setHint(I18n.t(digits > 0 ? "•".repeat(digits) : "Password")); code.setHintTextColor(Color.argb(90, Color.red(ink), Color.green(ink), Color.blue(ink)));
            code.setContentDescription(I18n.t(AppCode.label(kind))); code.setImportantForAutofill(android.view.View.IMPORTANT_FOR_AUTOFILL_NO);
            panel.addView(code, new android.widget.LinearLayout.LayoutParams(-1, -2));
            android.widget.TextView error = new android.widget.TextView(this); error.setTextColor(Color.rgb(255,155,54)); error.setTextSize(14); error.setGravity(android.view.Gravity.CENTER); error.setVisibility(android.view.View.GONE);
            panel.addView(error, new android.widget.LinearLayout.LayoutParams(-1, -2));
            android.widget.Button confirm = new android.widget.Button(this); confirm.setText(I18n.t("Confirm")); confirm.setAllCaps(false); confirm.setTextColor(Color.rgb(7,18,13));
            android.graphics.drawable.GradientDrawable shape = new android.graphics.drawable.GradientDrawable(); shape.setColor(accent); shape.setCornerRadius(12 * dp);
            confirm.setBackground(new android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x2807120d), shape, null)); confirm.setMinHeight((int) (48 * dp));
            android.widget.LinearLayout.LayoutParams confirmLayout = new android.widget.LinearLayout.LayoutParams(-1, -2); confirmLayout.topMargin = (int) (14 * dp); panel.addView(confirm, confirmLayout);
            final android.os.CancellationSignal[] biometric = { null };
            final boolean[] closed = { false };
            java.util.function.Consumer<Boolean> close = (ok) -> {
                if (closed[0]) return; closed[0] = true;
                if (biometric[0] != null) biometric[0].cancel();
                getSystemService(android.view.inputmethod.InputMethodManager.class).hideSoftInputFromWindow(code.getWindowToken(), 0);
                root.removeView(scrim); if (approvalOverlay == scrim) { approvalOverlay = null; approvalCancel = null; }
                applyCapturePolicy();
                if (ok) { approved[0] = true; appLock.opened(); }
                done.countDown();
            };
            if (fingerprint && android.os.Build.VERSION.SDK_INT >= 30) {
                android.widget.Button finger = new android.widget.Button(this, null, android.R.attr.borderlessButtonStyle); finger.setText(I18n.t("Use fingerprint")); finger.setAllCaps(false); finger.setTextColor(ink);
                finger.setOnClickListener(v -> {
                    biometric[0] = new android.os.CancellationSignal();
                    new android.hardware.biometrics.BiometricPrompt.Builder(this).setTitle(I18n.t(title)).setSubtitle(I18n.t("Confirm with your fingerprint"))
                        .setAllowedAuthenticators(android.hardware.biometrics.BiometricManager.Authenticators.BIOMETRIC_STRONG)
                        .setNegativeButton(I18n.t("Use app code"), getMainExecutor(), (d, w) -> code.requestFocus()).build()
                        .authenticate(biometric[0], getMainExecutor(), new android.hardware.biometrics.BiometricPrompt.AuthenticationCallback() {
                            @Override public void onAuthenticationSucceeded(android.hardware.biometrics.BiometricPrompt.AuthenticationResult result) { close.accept(true); }
                            // iOS 75: after too many failed scans, say so plainly and offer the app code (not Android's raw text).
                            @Override public void onAuthenticationError(int errorCode, CharSequence text) {
                                if (errorCode != android.hardware.biometrics.BiometricPrompt.BIOMETRIC_ERROR_LOCKOUT && errorCode != android.hardware.biometrics.BiometricPrompt.BIOMETRIC_ERROR_LOCKOUT_PERMANENT) return;
                                error.setText(I18n.t(AppLock.FINGERPRINT_LOCKED)); error.setVisibility(android.view.View.VISIBLE); code.requestFocus();
                            }
                        });
                });
                panel.addView(finger, new android.widget.LinearLayout.LayoutParams(-1, -2));
            }
            android.widget.Button cancel = new android.widget.Button(this, null, android.R.attr.borderlessButtonStyle); cancel.setText(I18n.t("Cancel")); cancel.setAllCaps(false); cancel.setTextColor(muted);
            cancel.setOnClickListener(v -> close.accept(false)); panel.addView(cancel, new android.widget.LinearLayout.LayoutParams(-1, -2));
            Runnable submit = () -> {
                String entered = code.getText().toString(); code.setText("");
                if (entered.isEmpty() || digits > 0 && entered.length() != digits || !confirm.isEnabled() || closed[0]) return;
                confirm.setEnabled(false); confirm.setText(I18n.t("Checking…")); error.setVisibility(android.view.View.GONE);
                new Thread(() -> {
                    String problem = null;
                    try { AppCode.verify(this, entered, this::eraseLocalWalletKey); } catch (Exception wrong) { problem = wrong.getMessage(); }
                    if (problem == null && store != null && store.vaultOpen() && !store.codeWrapped()) openVaultWithCode(entered);
                    final String shown = problem;
                    runOnUiThread(() -> {
                        confirm.setEnabled(true); confirm.setText(I18n.t("Confirm"));
                        if (shown == null) { close.accept(true); return; }
                        error.setText(I18n.t(shown)); error.setVisibility(android.view.View.VISIBLE); error.announceForAccessibility(I18n.t(shown));
                        if (data != null && !data.has("seed_hex")) { close.accept(false); openInterface(); }
                    });
                }, "parano1d-app-code-confirm").start();
            };
            confirm.setOnClickListener(v -> submit.run());
            code.setOnEditorActionListener((v, action, event) -> { submit.run(); return true; });
            if (digits > 0) code.addTextChangedListener(new android.text.TextWatcher() {
                public void beforeTextChanged(CharSequence t, int a, int b, int c) { }
                public void onTextChanged(CharSequence t, int a, int b, int c) { }
                public void afterTextChanged(android.text.Editable t) { if (t.length() == digits) submit.run(); }
            });
            android.widget.ScrollView scroll = new android.widget.ScrollView(this); scroll.setFillViewport(false); scroll.addView(panel);
            scrim.addView(scroll, new android.widget.FrameLayout.LayoutParams(-1, -2, android.view.Gravity.BOTTOM));
            getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE); // never in screenshots while open
            root.addView(scrim, new android.widget.FrameLayout.LayoutParams(-1, -1));
            approvalOverlay = scrim; approvalCancel = () -> close.accept(false);
            code.requestFocus();
            code.postDelayed(() -> { if (!closed[0]) getSystemService(android.view.inputmethod.InputMethodManager.class).showSoftInput(code, 0); }, 150);
        });
        if (!done.await(3, TimeUnit.MINUTES) || !approved[0]) { runOnUiThread(this::closeApprovalSheet); throw new Exception("Not confirmed. Nothing was changed."); }
    }
    private void reply(String id, JSONObject response) {
        if (id==null) return;
        if (id.startsWith("w:")) { WatchBridge.deliver(id, response); return; }
        final String script = "window.paramo1dReply(" + JSONObject.quote(id) + "," + response.toString() + ")";
        runOnUiThread(() -> { if (!isFinishing() && !isDestroyed()) web.evaluateJavascript(script, null); });
    }
    private JSONObject success(Object result) { try { return new JSONObject().put("ok", true).put("result", result); } catch (org.json.JSONException impossible) { throw new IllegalStateException(impossible); } }
    private JSONObject failure(Exception error) { try { return new JSONObject().put("ok", false).put("error", error.getMessage() == null ? "Operation failed" : error.getMessage()); } catch (org.json.JSONException impossible) { throw new IllegalStateException(impossible); } }
    private final class Bridge {
        /** Taps and typing (throttled by the page) restart the Auto-lock period. */
        @JavascriptInterface public void used() { AppLock.used(); }
        /** Languages (Dec 2026): the phone's language (es, zh-Hans, zh-Hant or en) and its table, for assets/i18n.js. */
        @JavascriptInterface public String locale() { return I18n.lang(MainActivity.this); }
        @JavascriptInterface public String i18nTable() { return I18n.tableJson(MainActivity.this); }
        /** Cancel during the large-payment pause. Not routed through the state worker, which is waiting out the pause. */
        @JavascriptInterface public void cancelLargeHold() { largeHoldCancelled = true; }
        /** The page's localStorage (DOM storage is off): read once at page start, then each change. See UiStore. */
        @JavascriptInterface public String uiStoreAll() { return UiStore.all(application); }
        @JavascriptInterface public void uiStoreSet(String key, String value) { UiStore.set(application, key, value); }
        @JavascriptInterface public void uiStoreRemove(String key) { UiStore.remove(application, key); }
        @JavascriptInterface public void ready() {
            runOnUiThread(() -> { if (!isFinishing() && !isDestroyed() && !appLock.needsUnlock()) hideLaunchScreen(); });
        }
        @JavascriptInterface public void request(String id, String encoded) {
            if (id.length() > 32 || encoded.length() > 2 * 1024 * 1024) { reply(id, failure(new Exception("Request exceeds limit"))); return; }
            // The USD price doesn't wait behind a long chat or wallet step on the shared worker (right after an import,
            // for example): with the wallet loaded and unlocked it goes straight to the asset worker. Same checks as below.
            if (encoded.length() < 200 && encoded.contains("\"usd_quote\"") && data != null && appLock != null && !appLock.needsUnlock()) {
                try {
                    JSONObject request = new JSONObject(encoded);
                    if ("usd_quote".equals(request.optString("op"))) {
                        if (offline()) { reply(id, failure(new Exception("Offline mode is on. Turn it off in Settings › Network to connect."))); return; }
                        final boolean tunnel = routeOn();
                        request.put("paranoid_mode", data.optBoolean("paranoid_mode"));
                        assetWorker.execute(() -> { try { reply(id, success(AssetIndex.handle(MainActivity.this, request, "", tunnel))); } catch (Exception failed) { reply(id, failure(failed)); } });
                        return;
                    }
                } catch (Exception fallThrough) { /* handled by the usual path below */ }
            }
            try { chatWorker.execute(() -> {
                try {
                    if (appLock.needsUnlock()) { runOnUiThread(MainActivity.this::showLockScreen); throw new Exception("Unlock Parano1d to continue."); }
                    if (data == null) { try { data = store.read(); } catch (SecureStore.NeedsPassphrase sealed) { runOnUiThread(MainActivity.this::showPassphraseGate); throw new Exception("Enter your key passphrase to open this wallet."); }
                        catch (SecureStore.NeedsUnlock closed) { runOnUiThread(MainActivity.this::openInterface); throw new Exception("Unlock Parano1d to continue."); } initializeFields(); }
                    JSONObject request = new JSONObject(encoded); String op = request.getString("op");
                    if (op.startsWith("cold_")) { coldOp(id, op, request); return; }
                    if (op.startsWith("translate_")) { translateOp(id, op, request); return; }
                    // iOS 55/251 (owner, 4 Dec: Android should too): a NOID payment can be approved in Offline mode. It is planned
                    // from this phone's saved verified balance only, signed only with enough time left in the chain's payment
                    // period, saved, and sent when the phone is back online, or carried over Bluetooth in chat.
                    // Gift cards, tokens and NFTs still need a connection.
                    boolean offlinePayment = offline() && !request.has("gift_key") && (op.equals("payment_preview")
                        || op.equals("payment_send") && data.optJSONObject("pending_review") != null && !data.getJSONObject("pending_review").has("gift_from"));
                    if (offlinePayment && op.equals("payment_preview")) request.put("use_cached", true);
                    if (offline() && OFFLINE_BLOCKED.contains(op) && !offlinePayment) throw new Exception("Offline mode is on. Turn it off in Settings › Network to connect.");
                    // Audit 176: only the Wear OS approval path (WatchBridge) may mark a NOID payment as approved on the watch.
                    // (Token/NFT approvals keep their own confirmed_to, checked in AssetSend.)
                    if (op.equals("payment_send")) for (String key : WATCH_APPROVAL_FIELDS) request.remove(key);
                    request.remove("gift_from"); request.remove("gift_view"); // set only here, from the key
                    // iOS 225/229: Max (send everything spendable minus the fee) is for the Send screen, gift card claims and
                    // take backs. A checkout or payment request always pays its exact amount, so neither Max nor the
                    // "amount short only by the fee becomes Max" rule ever applies to them.
                    if (!request.optString("invoice_id").isEmpty()) {
                        if (request.optBoolean("send_max")) throw new Exception("A payment request always pays its exact amount, so Max isn't available here.");
                        request.remove("allow_max");
                    }
                    if ((op.equals("payment_preview") || op.equals("payment_send")) && request.has("gift_key")) {
                        // NOID gift card claim (website #Claim?k=…): sweeps the card's address-0 NOID into this wallet.
                        // The key lives only in this request and the page's memory; it is never saved.
                        String giftKey = request.optString("gift_key");
                        if (!giftKey.matches("[0-9a-f]{64}")) throw new Exception("That isn't a valid gift card link.");
                        if (watchMode()) throw new Exception("Gift cards are claimed into a wallet with its master key.");
                        String giftFrom = deriveAccount(giftKey, 0);
                        if (giftFrom.equals(ownerAddress())) throw new Exception("That gift card is this wallet's own address.");
                        if (op.equals("payment_preview") && (!ownWalletAddress(request.optString("address")) || request.optBoolean("use_cached") || !request.optString("chat").isEmpty() || !request.optString("invoice_id").isEmpty()))
                            throw new Exception("A gift card is claimed into one of this phone's own wallets only.");
                        if (op.equals("payment_send")) { JSONObject review = data.optJSONObject("pending_review"); if (review == null || !giftFrom.equals(review.optString("gift_from"))) throw new Exception("Payment review has changed"); }
                        // 24 Dec (GiftCardGuard): this phone moves only a card's NOID, so a card is swept only after gift_check
                        // found no NFT on it. A name gift card would otherwise lose its name NFT on the card.
                        if (!giftFrom.equals(giftCleared)) throw new Exception("Check the gift card again before moving its NOID. Nothing was moved.");
                        request.put("gift_from", giftFrom).put("gift_view", true); // the card's view goes to gift- files, never this wallet's
                        if (op.equals("payment_preview")) clearGiftView(); // a fresh view; the send then uses the one this review made
                    } else if (op.equals("payment_send") && data.optJSONObject("pending_review") != null && data.getJSONObject("pending_review").has("gift_from")) throw new Exception("Payment review has changed");
                    // Like iOS: every send from the phone needs a fresh approval (fingerprint/phone screen lock or the app code).
                    // iOS 75: a payment approved before the tap (same amount, to the tapped phone, within 60 s) uses that approval once.
                    // 17 Dec (§2): a payment a site or app asked for (transfer_noid) takes the same extra steps as its transfers:
                    // the key passphrase when one is set, otherwise the recipient's last 4 characters, and above the per-site
                    // limit (500 NOID) its own confirmation. Nothing about it is trusted from the page.
                    boolean siteNoid = false; String siteTyped = request.optString("typed_last4").trim(); boolean overLimitOk = request.optBoolean("over_limit_confirmed");
                    if (op.equals("payment_send")) { request.remove("typed_last4"); request.remove("over_limit_confirmed"); }
                    if (op.equals("payment_send")) {
                        JSONObject pr = data.optJSONObject("pending_review");
                        java.math.BigInteger asked = pr == null || pr.has("gift_from") ? null : WalletLinkHub.micro(pr.optString("amount"));
                        siteNoid = asked != null && WalletLinkHub.noidRequestFor(pr.optString("to"), asked);
                        if (siteNoid) {
                            String to = pr.optString("to");
                            if (SiteApproval.needsLast4(true, store != null && store.sealed(), to, ownerAddress()) && !SiteApproval.last4Matches(to, siteTyped))
                                throw new Exception("Type the last 4 characters of the address it goes to.");
                            if (SiteApproval.overSiteLimit(asked) && !overLimitOk) throw new Exception("This is above the site's limit of 500 NOID. Confirm the amount first.");
                        }
                    }
                    if (op.equals("payment_send")) { if (siteNoid || !useTapApproval()) confirmUser("Send this payment"); largePaymentPause(data.optJSONObject("pending_review")); }
                    if (siteNoid && store != null && store.sealed() && !passphraseEveryApproval()) confirmPassphrase("Send a payment a website asked for");
                    if (op.equals("asset_send_approve")) {
                        // Rule 4 (11 Dec): a transfer a website asked for needs one more step every time, because the
                        // site's name is claimed, not proven: the key passphrase if one is set, otherwise the last 4
                        // characters of the recipient typed on the review.
                        boolean siteAsked = request.optBoolean("site_request") || WalletLinkHub.requestFor(request.optString("confirmed_to"));
                        boolean sealedKey = store != null && store.sealed();
                        // 15 Dec (owner, as iOS 104): nothing leaves the wallet when the tokens stay at this wallet's own
                        // address (a stake, or a plain move to itself; AssetSend checks confirmed_to is the reviewed
                        // recipient), so the "I understand" switch plus the screen lock approve it without the last 4.
                        // 20 Dec (as iOS 122): a site's burn of a name NFT has no recipient to type; the review's "I understand
                        // this can't be undone" tick (checked again by AssetSend) plus the screen lock approve it.
                        boolean burn = "burn_nft".equals(AssetSend.waitingAction(request.optString("review_hash")));
                        if (burn && !siteAsked) throw new Exception("A name can only be burned when a site asks for it. Nothing was signed.");
                        if (!burn && SiteApproval.needsLast4(siteAsked, sealedKey, request.optString("confirmed_to"), ownerAddress())) {
                            String to = request.optString("confirmed_to"), typed = request.optString("typed_last4").trim();
                            if (!SiteApproval.last4Matches(to, typed)) throw new Exception("Type the last 4 characters of the address it goes to.");
                        }
                        confirmUser(burn ? "Burn this name NFT" : "Send this token or NFT");
                        if (siteAsked && sealedKey && !passphraseEveryApproval()) confirmPassphrase(burn ? "Burn a name NFT a website asked for" : "Send a transfer a website asked for");
                    }
                    if (op.equals("payment_send") && WatchPolicy.confirmPhoneSends(MainActivity.this) && data.has("pending_review")) {
                        // Optional: approve phone sends on the Wear OS watch before anything is signed.
                        WatchBridge.confirmOnWatch(MainActivity.this, data.getJSONObject("pending_review"), error -> onWorker(() -> {
                            if (error != null) { reply(id, failure(error)); return; }
                            try { startChainAction(id, request); } catch (Exception failed) { reply(id, failure(failed)); }
                        }));
                        return;
                    }
                    if (op.equals("asset_send_approve") && WatchPolicy.confirmPhoneSends(MainActivity.this)) {
                        // Same optional watch confirmation as NOID sends (and iOS token/NFT approvals), before signing.
                        JSONObject shown = new JSONObject().put("to", request.optString("confirmed_to")).put("amount", request.optString("display_amount", "Token or NFT")).put("fee", request.optString("display_fee")).put("total", "");
                        WatchBridge.confirmOnWatch(MainActivity.this, shown, error -> onWorker(() -> {
                            if (error != null) { reply(id, failure(error)); return; }
                            try { startChainAction(id, request); } catch (Exception failed) { reply(id, failure(failed)); }
                        }));
                        return;
                    }
                    if (op.equals("asset_pending")) {
                        final JSONObject who = new JSONObject().put("profile", data.optJSONObject("profile") == null ? JSONObject.NULL : new JSONObject(data.getJSONObject("profile").toString()));
                        try { assetWorker.execute(() -> { try { reply(id, success(AssetSend.pending(who, getFilesDir()))); } catch (Exception failed) { reply(id, failure(failed)); } }); }
                        catch (java.util.concurrent.RejectedExecutionException busy) { reply(id, failure(new Exception("Busy. Try again in a moment."))); }
                        return;
                    }
                    if (op.startsWith("mining_")) {
                        final boolean tunnel = routeOn();
                        final String address = data.optJSONObject("profile") == null ? "" : data.getJSONObject("profile").optString("address");
                        try { miningWorker.execute(() -> mining(id, request, tunnel, address)); }
                        catch (java.util.concurrent.RejectedExecutionException busy) { reply(id, failure(new Exception("Busy. Try again in a moment."))); }
                        return;
                    }
                    if (op.equals("explorer_balance")) {
                        // Display-only estimate (iOS 188 item 52) and "Watch an address". Off in Parano1d mode and with App VPN.
                        final boolean blocked = data.optBoolean("paranoid_mode") || routeOn() || !privacyAllows("server_lookups");
                        final String target = data.optJSONObject("profile") == null && !watchMode() ? request.optString("address") : ownerAddress();
                        try { assetWorker.execute(() -> { try { reply(id, success(explorerBalance(target, blocked))); } catch (Exception failed) { reply(id, failure(failed)); } }); }
                        catch (java.util.concurrent.RejectedExecutionException busy) { reply(id, failure(new Exception("Busy. Try again in a moment."))); }
                        return;
                    }
                    if (op.equals("name_lookup")) {
                        // 18 Dec (NOID Names, as iOS 116): look up one typed @name, then check the holder on this phone's
                        // own verified State. Only the name is sent. Off in Parano1d mode, with App VPN, and with lookups off.
                        if (data.optBoolean("paranoid_mode") || routeOn()) throw new Exception("Name lookups are off in Parano1d mode. Use the address instead.");
                        if (!privacyAllows("server_lookups")) throw new Exception("Name lookups are off in your privacy level. Use the address instead.");
                        final String name = NoidNames.normalize(request.optString("name"));
                        if (name == null) throw new Exception("Names use a–z, 0–9 and _, 3 to 20 characters.");
                        final boolean pictures = privacyAllows("external_media");
                        try { assetWorker.execute(() -> { try { reply(id, success(nameLookup(name, pictures))); } catch (Exception failed) { reply(id, failure(failed)); } }); }
                        catch (java.util.concurrent.RejectedExecutionException busy) { reply(id, failure(new Exception("Busy. Try again in a moment."))); }
                        return;
                    }
                    if (op.equals("explorer_tx_body")) {
                        // 17 Dec (iOS 115 Explain): one transaction's body from the explorer, for "Explain this transaction". Display only.
                        if (data.optBoolean("paranoid_mode") || routeOn() || !privacyAllows("server_lookups"))
                            throw new Exception("Explain uses the public explorer, which is off in Parano1d mode, while App VPN is on, and when address lookups are off.");
                        final String txid = request.optString("txid").toLowerCase(java.util.Locale.ROOT);
                        if (!txid.matches("[0-9a-f]{64}")) throw new Exception("Paste a 64-character transaction id.");
                        try { assetWorker.execute(() -> { try {
                            JSONObject body = explorerJson("https://parano1dworld.com/api/explorer/tx?id=" + txid);
                            JSONObject tx = body.optJSONObject("tx");
                            if (!body.optBoolean("ok") || tx == null || !txid.equals(tx.optString("txid"))) throw new Exception("The explorer doesn't know this transaction yet.");
                            reply(id, success(new JSONObject().put("tx", tx).put("inputs", body.optJSONArray("inputs") == null ? new JSONArray() : body.getJSONArray("inputs"))
                                .put("outputs", body.optJSONArray("outputs") == null ? new JSONArray() : body.getJSONArray("outputs"))));
                        } catch (Exception failed) { reply(id, failure(failed)); } }); }
                        catch (java.util.concurrent.RejectedExecutionException busy) { reply(id, failure(new Exception("Busy. Try again in a moment."))); }
                        return;
                    }
                    if (op.equals("history_insights")) {
                        // 17 Dec (handoff-all-1217-history-nft-sales-and-token-buys, as iOS 113): explorer-reported history rows
                        // for this wallet, each read from its transaction body to tell a token buy or an NFT sale from a
                        // deposit, and who it was with. Display only. Off in Parano1d mode, with App VPN and with address
                        // lookups off. At most 12 new bodies and 10 listing lookups per call; answers are kept in memory.
                        if (data.optBoolean("paranoid_mode") || routeOn() || !privacyAllows("server_lookups"))
                            throw new Exception("Explorer history is off in Parano1d mode, while App VPN is on, and when address lookups are off.");
                        final String me = ownerAddress();
                        final JSONArray listings = request.optJSONArray("listings") == null ? new JSONArray() : request.getJSONArray("listings");
                        try { assetWorker.execute(() -> { try { reply(id, success(historyInsights(me, listings))); } catch (Exception failed) { reply(id, failure(failed)); } }); }
                        catch (java.util.concurrent.RejectedExecutionException busy) { reply(id, failure(new Exception("Busy. Try again in a moment."))); }
                        return;
                    }
                    if (op.equals("social_feed")) {
                        // 13 Dec (Social screen): the website's own cached, curated $NOID feed. Public data only; the request
                        // carries nothing about the wallet. Not in Parano1d mode, and not while App VPN is on (it would go
                        // around the tunnel).
                        final String window = request.optString("window", "7d");
                        if (!SocialWindow.valid(window)) throw new Exception("Unknown window.");
                        if (data.optBoolean("paranoid_mode")) throw new Exception("Social is off in Parano1d mode: it would call our server.");
                        if (routeOn()) throw new Exception("Social is off while App VPN is on.");
                        try { assetWorker.execute(() -> { try {
                            // 17 Dec: 90d falls back to all while the website refuses it (SocialWindow.attempts).
                            JSONObject feed = null; Exception last = null;
                            for (String asked : SocialWindow.attempts(window)) try {
                                JSONObject got = explorerJson("https://parano1dworld.com/api/explorer/social?window=" + asked + "&sort=reposts");
                                if (!got.optBoolean("ok", true)) throw new Exception("Social is unavailable right now.");
                                feed = got; break;
                            } catch (Exception refused) { last = refused; }
                            if (feed == null) throw last;
                            reply(id, success(feed));
                        } catch (Exception failed) { reply(id, failure(new Exception("Social is unavailable right now. Try again later."))); } }); }
                        catch (java.util.concurrent.RejectedExecutionException busy) { reply(id, failure(new Exception("Busy. Try again in a moment."))); }
                        return;
                    }
                    if (op.equals("gift_card_held")) {
                        // 13 Dec (gift card picture only once loaded): what one of this phone's own cards holds, by its public
                        // address, so the picture, share message and print show the held amount, never the typed one.
                        requireGiftCards();
                        final String card = request.optString("address");
                        boolean known = false;
                        JSONArray saved = giftCardList();
                        for (int i = 0; i < saved.length(); i++) if (card.equals(saved.getJSONObject(i).optString("address"))) known = true;
                        if (!known || !WalletKeys.validAddress(card)) throw new Exception("That card isn't on this phone.");
                        if (data.optBoolean("paranoid_mode") || routeOn() || !privacyAllows("server_lookups"))
                            throw new Exception("The card's balance is checked through the public explorer, which is off in Parano1d mode, while App VPN is on, and when address lookups are off.");
                        try { assetWorker.execute(() -> { try {
                            String raw = explorerAddress(card).optString("balance_micronoid", "");
                            if (!raw.matches("[0-9]{1,20}")) throw new Exception("Explorer balance unavailable.");
                            reply(id, success(new JSONObject().put("address", card).put("micro", raw).put("fetched_ms", System.currentTimeMillis())));
                        } catch (Exception failed) { reply(id, failure(failed)); } }); }
                        catch (java.util.concurrent.RejectedExecutionException busy) { reply(id, failure(new Exception("Busy. Try again in a moment."))); }
                        return;
                    }
                    if (op.equals("charge_create") || op.equals("charge_check")) {
                        // Get paid (iOS 207 port). The explorer is only a hint of where to look; Paid ✓ comes from this
                        // phone's own receipt check (charge_check) against its accepted verified chain.
                        if (data.optBoolean("paranoid_mode") || routeOn())
                            throw new Exception("Get paid looks for the payment through the public explorer, which is off in Parano1d mode and while App VPN is on.");
                        if (!privacyAllows("server_lookups"))
                            throw new Exception("Get paid looks for the payment through the public explorer. Turn on address lookups in Privacy level to use it.");
                        final String owner = ownerAddress();
                        final JSONObject settings = new JSONObject(data.getJSONObject("settings").toString());
                        final long verifiedHeight = data.getJSONObject("chain").optLong("height", 0);
                        final JSONObject open = data.optJSONObject("merchant_charge") == null ? null : new JSONObject(data.getJSONObject("merchant_charge").toString());
                        if (op.equals("charge_check") && (open == null || chargeChecking)) { reply(id, success(MerchantCharge.view(data.optJSONObject("merchant_charge"), owner, null))); return; }
                        if (op.equals("charge_create") && verifiedHeight <= 0) throw new Exception("Update your balance first, so this phone has a verified chain to check the payment against.");
                        chargeChecking = true;
                        try { assetWorker.execute(() -> {
                            JSONObject made = null, receipt = null; String status = null, seen = null, second = null; boolean forget = false, secondLooked = false; Exception failed = null;
                            try {
                                if (op.equals("charge_create")) made = MerchantCharge.make(owner, request, explorerHistory(owner), verifiedHeight);
                                else if (open.optString("address").equals(owner) && !(open.has("paid_txid") && (open.optBoolean("finalized") || open.optLong("confirmations") >= MerchantCharge.FINAL))
                                        && !(open.has("paid_txid") && System.currentTimeMillis() - open.optLong("checked_ms") < 30_000)) {
                                    seen = open.has("paid_txid") ? open.getString("paid_txid") : open.has("seen_txid") ? open.getString("seen_txid") : MerchantCharge.candidate(open, explorerHistory(owner));
                                    if (seen != null) {
                                        File artifacts = new File(getFilesDir(), "artifacts"), chain = new File(getFilesDir(), "chain");
                                        JSONObject location = withEndpoints(settings, new JSONObject().put("op", "transaction_status").put("txid", seen).put("rpc", settings.optString("rpc"))
                                            .put("artifacts", artifacts.getAbsolutePath()).put("data_dir", chain.getAbsolutePath()));
                                        if (!seen.equals(location.optString("txid"))) throw new Exception("Transaction lookup identity mismatch.");
                                        if (!"included".equals(location.optString("stage")) || location.optString("receipt_hex").isEmpty()) status = "Payment seen, not in a block yet.";
                                        else {
                                            installParameters(artifacts);
                                            JSONObject accepted = new JSONObject(new String(java.nio.file.Files.readAllBytes(new File(chain, "accepted.json").toPath()), StandardCharsets.UTF_8));
                                            String bundle = accepted.getString("bundle");
                                            if (!bundle.startsWith("candidate-") || bundle.contains("/")) throw new Exception("Invalid accepted bundle location");
                                            try {
                                                receipt = nativeResult(new JSONObject().put("op", "charge_check").put("expected_txid", seen).put("receipt_hex", location.getString("receipt_hex"))
                                                    .put("address", owner).put("amount_micronoid", open.getString("amount_micronoid")).put("artifacts", artifacts.getAbsolutePath())
                                                    .put("bundle", new File(chain, bundle).getAbsolutePath()));
                                            } catch (Exception notYet) {
                                                String message = String.valueOf(notYet.getMessage());
                                                if (message.contains("does not pay the charge") || message.contains("another payment")) { forget = true; seen = null; }
                                                else if (message.contains("Synchronize")) status = "Payment seen. Waiting for this phone's verified chain to reach its block.";
                                                else throw notYet;
                                            }
                                        }
                                    }
                                }
                                // Stores handoff (3 Dec) #8: a second payment of the same exact amount after this charge was paid.
                                // An explorer hint, at most once a minute; it is never matched to a sale.
                                if (op.equals("charge_check") && open.has("paid_txid") && open.optString("address").equals(owner) && System.currentTimeMillis() - open.optLong("second_checked_ms") >= 60_000) {
                                    try { second = MerchantCharge.secondPayment(open, explorerHistory(owner)); secondLooked = true; } catch (Exception notNow) { }
                                }
                            } catch (Exception error) { failed = error; }
                            final JSONObject createdCharge = made, verified = receipt; final String note = status, hint = seen, extraPaid = second; final boolean drop = forget, looked = secondLooked; final Exception problem = failed;
                            postChainResult(() -> { try {
                                chargeChecking = false;
                                if (op.equals("charge_create")) {
                                    if (problem != null) { reply(id, failure(new Exception(problem.getMessage() == null || problem.getMessage().startsWith("Explorer") ? "Couldn't read this address's history. Try again in a moment." : problem.getMessage()))); return; }
                                    if (!owner.equals(ownerAddress())) { reply(id, failure(new Exception("The wallet changed. Try again."))); return; }
                                    data.put("merchant_charge", createdCharge); store.save(data);
                                    reply(id, success(MerchantCharge.view(createdCharge, owner, null))); return;
                                }
                                JSONObject current = data.optJSONObject("merchant_charge");
                                if (current == null || !current.optString("id").equals(open.optString("id"))) { reply(id, success(MerchantCharge.view(current, ownerAddress(), null))); return; }
                                if (problem != null) { reply(id, success(MerchantCharge.view(current, ownerAddress(), "Couldn't check right now. Trying again."))); return; }
                                if (looked) { current.put("second_checked_ms", System.currentTimeMillis()); if (extraPaid != null) current.put("second_txid", extraPaid); }
                                if (drop) current.remove("seen_txid"); else if (hint != null && !current.has("paid_txid")) current.put("seen_txid", hint);
                                if (verified != null) { if (!MerchantCharge.apply(current, verified)) current.remove("seen_txid"); current.put("checked_ms", System.currentTimeMillis()); }
                                store.save(data);
                                reply(id, success(MerchantCharge.view(current, ownerAddress(), verified == null ? note : null)));
                            } catch (Exception ignored) { try { reply(id, failure(ignored)); } catch (Exception alsoIgnored) { } } });
                        }); }
                        catch (java.util.concurrent.RejectedExecutionException busy) { chargeChecking = false; reply(id, failure(new Exception("Busy. Try again in a moment."))); }
                        return;
                    }
                    if (op.equals("merch_balance")) {
                        // Merch gift card (store credit for the website shop): balance only. Sends only the card code.
                        requireMerchCheck();
                        String clean = request.optString("code").toUpperCase(java.util.Locale.ROOT).replaceAll("[^A-Z0-9]", "");
                        if (!clean.matches("NOID[A-Z0-9]{16}")) throw new Exception("Enter a code like NOID-XXXX-XXXX-XXXX-XXXX.");
                        final String code = "NOID-" + clean.substring(4, 8) + "-" + clean.substring(8, 12) + "-" + clean.substring(12, 16) + "-" + clean.substring(16, 20);
                        try { assetWorker.execute(() -> { try { reply(id, success(merchBalance(code))); } catch (Exception failed) { reply(id, failure(failed)); } }); }
                        catch (java.util.concurrent.RejectedExecutionException busy) { reply(id, failure(new Exception("Busy. Try again in a moment."))); }
                        return;
                    }
                    if (op.equals("gift_card_next") || op.equals("gift_card_find") || op.equals("gift_card_reclaim")) {
                        // Gift cards made from this wallet (iOS 214): card number n's key is HMAC-SHA-256 of the master key
                        // (GiftCardKeys), so unclaimed cards can be taken back. Each action is approved once; the explorer
                        // only tells which numbers are used. Keys go to the page's memory for that one card, never saved.
                        requireGiftCards();
                        if (!data.has("seed_hex") || watchMode()) throw new Exception("Gift cards are made from a wallet with its master key.");
                        if (data.optBoolean("paranoid_mode") || routeOn())
                            throw new Exception("Gift cards check their card numbers through the public explorer, which is off in Parano1d mode and while App VPN is on.");
                        final String seed = WalletAccounts.activeSeed(data), root = giftRoot();
                        final JSONArray savedCards = new JSONArray(giftCardList().toString());
                        final JSONObject args = request;
                        try { assetWorker.execute(() -> { try { reply(id, success(giftNumbers(op, args, seed, root, savedCards))); } catch (Exception failed) { reply(id, failure(failed)); } }); }
                        catch (java.util.concurrent.RejectedExecutionException busy) { reply(id, failure(new Exception("Busy. Try again in a moment."))); }
                        return;
                    }
                    if (op.equals("app_store_link")) {
                        // The App Store edition's page once it is live, for the "Get the app" line on gift cards (as iOS):
                        // Apple's public lookup is asked with only the bundle ID. Nothing in Parano1d mode or with App VPN.
                        requireGiftCards();
                        final boolean quiet = data.optBoolean("paranoid_mode") || routeOn();
                        try { assetWorker.execute(() -> { try { reply(id, success(new JSONObject().put("url", appStoreLink(quiet)))); } catch (Exception failed) { reply(id, failure(failed)); } }); }
                        catch (java.util.concurrent.RejectedExecutionException busy) { reply(id, failure(new Exception("Busy. Try again in a moment."))); }
                        return;
                    }
                    if (op.equals("gift_check")) {
                        // Reads a gift card's verified NOID balance (address 0 of its key) without saving the key or
                        // touching this wallet's own balance view. A failed check never says "empty".
                        final String giftKey = request.optString("gift_key"); request.remove("gift_key");
                        if (!giftKey.matches("[0-9a-f]{64}")) throw new Exception("That isn't a valid gift card link.");
                        // One chain check at a time: never alongside the wallet's own check, and only on a phone that has
                        // already verified the chain (so a claim never starts a long first sync of its own).
                        if (data.getJSONObject("chain").optBoolean("running") || pendingChain != null || giftChecking) throw new Exception("Wait for the current wallet check, then try again.");
                        if (data.getJSONObject("chain").optLong("height", 0) <= 0) throw new Exception("Update your balance first, so this phone has a verified chain to check the gift card against.");
                        final JSONObject giftSettings = new JSONObject(data.getJSONObject("settings").toString());
                        final boolean giftParanoid = data.optBoolean("paranoid_mode");
                        final String own = watchMode() ? "" : ownerAddress();
                        giftChecking = true;
                        try { assetWorker.execute(() -> { try {
                            String from = deriveAccount(giftKey, 0);
                            if (from.equals(own)) throw new Exception("That gift card is this wallet's own address.");
                            File artifacts = new File(getFilesDir(), "artifacts"), chainDir = new File(getFilesDir(), "chain");
                            installParameters(artifacts);
                            JSONObject args = new JSONObject().put("op", "wallet_sync").put("artifacts", artifacts.getAbsolutePath()).put("data_dir", chainDir.getAbsolutePath())
                                .put("seed_hex", giftKey).put("account_index", 0).put("paranoid_mode", giftParanoid).put("rpc", giftSettings.optString("rpc")).put("gift_view", true);
                            clearGiftView();
                            JSONObject checked = withEndpoints(giftSettings, args);
                            if (checked.optBoolean("deferred") || !checked.has("balance_micronoid")) throw new Exception("not checked");
                            // 24 Dec (GiftCardGuard): does the card also hold a name or another NFT? This phone's verified State
                            // first; the website's name pointer as well when it can be asked (never in Parano1d mode).
                            giftCleared = null;
                            org.json.JSONArray verifiedNfts = null; String pointer = null;
                            try { verifiedNfts = GiftCardGuard.verifiedNfts(AssetIndex.assets(artifacts, chainDir, from), from); } catch (Exception noState) { }
                            try { Object[] pointerAnswer = nameFetch("https://parano1dworld.com/api/names/by-address/" + from, 64 * 1024); pointer = GiftCardGuard.pointerName((Integer) pointerAnswer[0], (byte[]) pointerAnswer[1]); } catch (Exception noPointer) { }
                            Integer explorerNfts = null; // asked only when this phone has no verified State of its own
                            if (verifiedNfts == null) try { Object[] holdingsAnswer = nameFetch("https://parano1dworld.com/api/explorer/holdings?id=" + from, 2 * 1024 * 1024); explorerNfts = GiftCardGuard.explorerNftCount((Integer) holdingsAnswer[0], (byte[]) holdingsAnswer[1]); } catch (Exception noHoldings) { }
                            JSONObject nftVerdict = GiftCardGuard.verdict(verifiedNfts, pointer, explorerNfts);
                            if (!nftVerdict.optBoolean("holds_nft")) giftCleared = from;
                            JSONObject giftAnswer = new JSONObject().put("gift_address", from).put("balance", checked.optString("balance")).put("balance_micronoid", checked.optString("balance_micronoid"))
                                .put("height", checked.optLong("balance_height", checked.optLong("height")));
                            for (java.util.Iterator<String> nftFields = nftVerdict.keys(); nftFields.hasNext(); ) { String nftField = nftFields.next(); giftAnswer.put(nftField, nftVerdict.get(nftField)); }
                            reply(id, success(giftAnswer));
                        } catch (Exception failed) {
                            String message = String.valueOf(failed.getMessage());
                            reply(id, failure(new Exception(message.contains("own address") || message.equals(GiftCardGuard.UNKNOWN) ? message : "Couldn't check this gift card right now. Nothing was changed; try again in a moment.")));
                        } finally { clearGiftView(); giftChecking = false; } }); }
                        catch (java.util.concurrent.RejectedExecutionException busy) { giftChecking = false; reply(id, failure(new Exception("Busy. Try again in a moment."))); }
                        return;
                    }
                    if (op.equals("staking_info")) {
                        // 15 Dec (website handoff): fund payouts and the estimated reward for this wallet's ONE stakes, from the
                        // public explorer (like a gift card's balance: not in Parano1d mode, with App VPN on, or with address
                        // lookups off). Nothing is claimed; a stake unlocks by itself.
                        if (data.optBoolean("paranoid_mode") || routeOn() || !privacyAllows("server_lookups"))
                            throw new Exception("Staking rewards are checked through the public explorer, which is off in Parano1d mode, while App VPN is on, and when address lookups are off.");
                        final String owner = ownerAddress();
                        final String previewUnits = request.optString("preview_units").matches("\\d{1,30}") ? request.optString("preview_units") : null;
                        try { assetWorker.execute(() -> { try {
                            JSONObject info = fetchStaking(owner);
                            reply(id, success(StakingInfo.withEstimate(info, previewUnits)));
                        } catch (Exception failed) { reply(id, failure(new Exception("Staking details are unavailable right now. Try again later."))); } }); }
                        catch (java.util.concurrent.RejectedExecutionException busy) { reply(id, failure(new Exception("Busy. Try again in a moment."))); }
                        return;
                    }
                    if (AssetIndex.OPS.contains(op)) {
                        // Privacy level (iOS 68): token and NFT details and pictures come from tradedata.parano1d.org.
                        if ((op.equals("asset_media") || op.equals("asset_image") || op.equals("asset_save") || op.equals("asset_profile_picture") || op.equals("asset_wallpaper") || op.equals("asset_share"))
                            && (!privacyAllows("server_lookups") || !privacyAllows("external_media")))
                            throw new Exception(data.optBoolean("paranoid_mode") ? "Token and NFT pictures are off in Parano1d mode." : "Token and NFT pictures are off in your privacy level. Turn on pictures in Privacy level to see them.");
                        final String owner = ownerAddress();
                        final boolean tunnel = routeOn();
                        if (op.equals("usd_quote")) request.put("paranoid_mode", data.optBoolean("paranoid_mode"));
                        try { assetWorker.execute(() -> { try {
                            long began = android.os.SystemClock.elapsedRealtime();
                            JSONObject answer;
                            try { answer = AssetIndex.handle(MainActivity.this, request, owner, tunnel); }
                            catch (Exception failed) { if (op.equals("assets")) SpeedHealth.record(application, "assets", android.os.SystemClock.elapsedRealtime() - began, false, failed.getMessage()); throw failed; }
                            if (op.equals("assets")) SpeedHealth.record(application, "assets", android.os.SystemClock.elapsedRealtime() - began, true, null);
                            if (op.equals("assets")) WalletAlerts.observeAssets(application, owner, answer.optJSONObject("holdings"), visible);
                            reply(id, success(answer));
                            if (op.equals("assets") && !tunnel) refreshStakingQuietly(owner, answer.optJSONObject("holdings"));
                        } catch (Exception failed) { reply(id, failure(failed)); } }); }
                        catch (java.util.concurrent.RejectedExecutionException busy) { reply(id, failure(new Exception("Loading artwork. Try again in a moment."))); }
                        return;
                    }
                    if (CHAIN_ACTIONS.contains(op)) { startChainAction(id, request); return; }
                    reply(id, success(handle(request)));
                } catch (Exception error) { reply(id, failure(error)); }
            }); } catch (Exception busy) { reply(id, failure(new Exception("Please wait for the current operation"))); }
        }
    }

    /** iOS 237 #14: the key for sealed verification records, so a relaunch doesn't verify the same saved proof again.
     *  A random secret kept only in this phone's encrypted store, mixed with the app build number, so every update
     *  verifies in full once (intended). No key, or any change to the verified files, means a full verification. */
    private static volatile boolean sealKeySet;
    private static void applySealKey() {
        if (sealKeySet || data == null) return;
        try {
            if (!data.optString("seal_secret").matches("[0-9a-f]{64}")) { data.put("seal_secret", randomHex(32)); store.save(data); }
            java.security.MessageDigest sha = java.security.MessageDigest.getInstance("SHA-256");
            sha.update(("Parano1d/verified-seal/android/" + BuildConfig.VERSION_CODE + "/").getBytes(StandardCharsets.UTF_8));
            sha.update(data.getString("seal_secret").getBytes(StandardCharsets.UTF_8));
            StringBuilder key = new StringBuilder(); for (byte b : sha.digest()) key.append(String.format(java.util.Locale.ROOT, "%02x", b & 255));
            AssetSend.node(new JSONObject().put("op", "verified_seal_key").put("key", key.toString()));
            sealKeySet = true;
        } catch (Throwable unavailable) { } // without a key every launch verifies in full, as before
    }
    private static void initializeFields() throws Exception {
        if (data != null) ParanoidNetwork.on = data.optBoolean("paranoid_mode");
        // Bring-your-own VPN (6 Dec): the old App VPN went through our relay, which the app no longer uses. A phone that had
        // it on and has no imported configuration goes back to its normal connection instead of waiting for a tunnel.
        if (data != null && application != null && data.optBoolean("protected_route")) { boolean imported = true; try { imported = userVpn() != null; } catch (Exception unreadable) { }
            if (!imported) { data.put("protected_route", false); data.remove("tunnel_config"); } }
        for (String key : new String[]{"contacts", "messages", "receipts", "outbox", "observations", "watches", "prepared_payments", "envelopes"}) if (!data.has(key)) data.put(key, new JSONArray());
        if (!data.has("settings")) data.put("settings", new JSONObject().put("relays", new JSONArray().put("https://chat.parano1d.org")).put("rpc", "https://chat.parano1d.org/chain"));
        if (!data.has("cursors")) data.put("cursors", new JSONObject());
        if (store != null) applySealKey();
        if (!data.has("read_messages")) data.put("read_messages", new JSONObject());
        if (!data.has("drafts")) data.put("drafts", new JSONObject());
        if (!data.has("chain")) data.put("chain", new JSONObject());
        if (!data.has("background_delivery")) data.put("background_delivery",true);
        if (!data.has("paranoid_mode")) data.put("paranoid_mode",false);
        if (!data.has("public_chat")) data.put("public_chat", true); // one-time: chat was switched off by Paranoid mode before
        migratePrivacy();
        publicChatEnabled = publicRoomOn();
        nativeResult(new JSONObject().put("op","wallet_mode").put("enabled",data.optBoolean("paranoid_mode")));
        logWalletMetrics("Saved P2P check");
        data.put("connection", new JSONObject().put("online", false));
        data.getJSONObject("chain").put("running", false);
        if (data.has("seed_hex") && (data.optBoolean("background_delivery") || data.optBoolean("protected_route")) && !DeliveryService.isRunning()) {
            try { application.startForegroundService(new Intent(application, DeliveryService.class)); } catch (RuntimeException requiresForeground) { }
        }
        if (data.optBoolean("protected_route") && !protectedRoute) beginProtection();
        if (!data.has("next_address")) data.put("next_address", 1);
        // Audit fixes: chat version 2 (accepted senders, 8-day tombstones). Keeps all history.
        if (ChatInbox.migrate(data, System.currentTimeMillis())) store.save(data);
    }
    // ---- Privacy levels (iOS 68 / 264): Private (new installs), Fast (opt-in) and Parano1d (strictest, switches locked) ----
    static final String[] PRIVACY_SWITCHES = {"wallet_via_nodes", "server_lookups", "live_prices", "external_media"};
    /** Private: wallet data from blockchain peers only, no address or asset lookups, no pictures, live USD estimates on
     *  (they never include an address). Fast: everything on. */
    static JSONObject privacyPreset(String level) throws Exception {
        boolean fast = "fast".equals(level);
        return new JSONObject().put("wallet_via_nodes", fast).put("server_lookups", fast).put("live_prices", true).put("external_media", fast);
    }
    /** Existing installs keep what they had (Parano1d stays Parano1d; everyone else becomes Fast with their current
     *  switches). A phone with no wallet yet is a new install and starts in Private. */
    private static void migratePrivacy() throws Exception {
        JSONObject prefs = data.optJSONObject("prefs"); if (prefs == null) { prefs = new JSONObject().put("live_prices", true); data.put("prefs", prefs); }
        if (!prefs.has("privacy_level")) {
            if (data.has("seed_hex") || data.has("watch_address")) {
                prefs.put("privacy_level", "fast");
                for (String key : PRIVACY_SWITCHES) prefs.put(key, prefs.optBoolean(key, true));
                if (store != null) store.save(data);
            } else {
                JSONObject preset = privacyPreset("private"); prefs.put("privacy_level", "private");
                for (String key : PRIVACY_SWITCHES) prefs.put(key, preset.getBoolean(key));
            }
        }
        savePrivacyFlags();
    }
    /** One switch as it applies now. Parano1d mode turns the server ones off; a missing switch keeps the old behaviour. */
    static boolean privacyAllows(String key) {
        JSONObject loaded = data;
        if (loaded == null) return application == null || application.getSharedPreferences("privacy", MODE_PRIVATE).getBoolean(key, true);
        if (loaded.optBoolean("paranoid_mode") && !"live_prices".equals(key)) return false;
        JSONObject prefs = loaded.optJSONObject("prefs");
        return prefs == null || prefs.optBoolean(key, true);
    }
    /** The background node job runs without the wallet loaded: it reads the wallet route from here. */
    private static void savePrivacyFlags() {
        try { application.getSharedPreferences("privacy", MODE_PRIVATE).edit().putBoolean("wallet_via_nodes", privacyAllows("wallet_via_nodes")).apply(); } catch (Exception ignored) { }
    }
    static JSONObject privacyView() throws Exception {
        boolean paranoid = data.optBoolean("paranoid_mode");
        JSONObject prefs = data.optJSONObject("prefs") == null ? new JSONObject() : data.getJSONObject("prefs");
        String level = paranoid ? "parano1d" : prefs.optString("privacy_level", "fast");
        JSONObject preset = privacyPreset(paranoid ? "fast" : level), switches = new JSONObject(), effective = new JSONObject();
        boolean custom = false;
        for (String key : PRIVACY_SWITCHES) {
            boolean on = prefs.optBoolean(key, true); switches.put(key, on); effective.put(key, privacyAllows(key));
            if (!paranoid && on != preset.getBoolean(key)) custom = true;
        }
        return new JSONObject().put("level", level).put("saved_level", prefs.optString("privacy_level", "fast")).put("custom", custom).put("locked", paranoid).put("switches", switches).put("effective", effective);
    }
    private static void ensureDefaultDelivery() {
        if (data==null || !data.has("seed_hex") || !(data.optBoolean("background_delivery",true) || data.optBoolean("protected_route")) || DeliveryService.isRunning()) return;
        try { application.startForegroundService(new Intent(application,DeliveryService.class)); } catch(RuntimeException requiresForeground) {}
    }
    private static JSONObject view() throws Exception {
        if (data != null) ParanoidNetwork.on = data.optBoolean("paranoid_mode");
        JSONObject result = new JSONObject();
        for (String key : new String[]{"profile", "invite", "contacts", "messages", "receipts", "settings", "chain", "connection", "observations", "drafts"}) if (data.has(key)) result.put(key, data.get(key));
        result.put("messages",ChatPolicy.messages(data.getJSONArray("messages"),!publicChatEnabled));
        result.put("observations",ChatPolicy.messages(data.getJSONArray("observations"),!publicChatEnabled));
        JSONArray pending = new JSONArray(), packets = data.getJSONArray("prepared_payments");
        for (int i = 0; i < packets.length(); i++) { JSONObject packet = packets.getJSONObject(i), entry = new JSONObject(); for (String key : new String[]{"txid", "to", "from", "amount", "fee", "submitted", "created_ms", "delivery_error", "chat", "invoice_id", "valid_through_height", "replaced_by", "indexed_height", "outcome", "outcome_height", "send_by_ms"}) if (packet.has(key)) entry.put(key, packet.get(key));
            // iOS 38/237 #18: the coins this payment uses ("slot:creation"), so Available leaves out exactly those.
            JSONArray inputs = packet.optJSONObject("reservation") == null ? null : packet.getJSONObject("reservation").optJSONArray("inputs");
            if (inputs != null) { JSONArray used = new JSONArray(); for (int k = 0; k < inputs.length() && k < 600; k++) { JSONObject x = inputs.optJSONObject(k); if (x != null && x.has("creation_id")) used.put(x.optLong("slot_index") + ":" + x.get("creation_id")); } entry.put("coins_used", used); }
            pending.put(entry); }
        result.put("prepared_payments", pending);
        try { JSONArray stakes = data.optJSONArray("stakes"), mine = new JSONArray(); String me = stakes == null || stakes.length() == 0 ? "" : ownerAddress(); for (int i = 0; stakes != null && i < stakes.length(); i++) if (me.equals(stakes.getJSONObject(i).optString("owner"))) mine.put(stakes.getJSONObject(i)); result.put("stakes", mine); } catch (Exception noWallet) { result.put("stakes", new JSONArray()); }
        try { result.put("staking_rewards", application == null ? new JSONArray() : WalletAlerts.rewardTxids(application, ownerAddress())); } catch (Exception noWallet) { result.put("staking_rewards", new JSONArray()); } // 15 Dec: fund payouts → "Staking reward" // 14 Dec: stake history cards, this wallet's own
        if (data.optJSONObject("other_balances") != null && !data.optBoolean("paranoid_mode")) result.put("other_balances", data.getJSONObject("other_balances"));
        if (data.optJSONObject("saved_balances") != null) result.put("saved_balances", data.getJSONObject("saved_balances"));
        if (WALLET_LINK && WalletLinkHub.host != null) result.put("wallet_link", WalletLinkHub.view()); // internal edition only // peer review 8 Dec: encrypted, not WebView storage
        { JSONObject check = data.optJSONObject("source_check"); if (check != null && check.optString("owner").equals(ownerAddress()) && !data.optBoolean("paranoid_mode")) result.put("source_check", check); }
        result.put("paranoid_mode",data.optBoolean("paranoid_mode"));
        result.put("profile_named",data.optBoolean("profile_named",true));
        result.put("online_delivery", data.getJSONObject("settings").optJSONArray("relays") != null && data.getJSONObject("settings").getJSONArray("relays").length() > 0);
        if (watchMode()) {
            // Home renders the watched address like a wallet, labelled WATCH-ONLY; chat and sending stay off.
            result.put("watch_only", true).put("watch_address", data.getString("watch_address"))
                  .put("profile", new JSONObject().put("address", data.getString("watch_address")).put("name", "Watch-only").put("id", "00".repeat(32)));
        }
        if (data.has("wallet_name")) result.put("wallet_name",data.getString("wallet_name"));
        if (data.has("seed_hex") && data.optJSONArray("wallets") != null) {
            // iOS Wallets and accounts: the wallet side shows the selected account; chat keeps its own identity.
            JSONObject shown = new JSONObject(data.getJSONObject("profile").toString()).put("address", WalletAccounts.activeAddress(data));
            result.put("profile", shown).put("chat_address", data.getJSONObject("profile").optString("address"))
                  .put("wallet_name", WalletAccounts.activeName(data)).put("accounts", WalletAccounts.summary(data));
        }
        result.put("community_paused",!publicChatEnabled).put("private_only",!data.optBoolean("public_chat", true));
        result.put("chat_safety", chatSafety());
        result.put("moderation", ModerationFeed.view(application, data));
        try { result.put("app_version", application.getPackageManager().getPackageInfo(application.getPackageName(), 0).versionName); } catch (Exception ignored) { }
        result.put("prefs", data.optJSONObject("prefs") == null ? new JSONObject().put("live_prices", true) : data.getJSONObject("prefs"));
        // iOS parity (update 199 follow-up): Offline mode, wallet activity alerts and the Auto-lock period.
        result.put("low_memory_first_sync", lowMemoryFirstSync());
        result.put("offline", offline()).put("alerts", WalletAlerts.state(application)).put("auto_lock_seconds", AppLock.awaySeconds(application));
        result.put("nearby", NearbyService.snapshot());
        result.put("cold", coldView());
        result.put("mesh", meshState).put("mesh_help", data.optBoolean("mesh_help"));
        result.put("privacy", privacyView());
        result.put("key_passphrase", store != null && store.sealed());
        result.put("vault", new JSONObject().put("in_use", store != null && store.vaultInUse()).put("screen_lock", store != null && store.deviceWrapped()).put("app_code", store != null && store.codeWrapped()));
        if (tapApproval != null && TapApproval.live(tapApproval, System.currentTimeMillis())) result.put("tap_approval", tapApproval);
        result.put("tap", tapState).put("tap_received", data.optJSONArray("tap_received") == null ? new JSONArray() : data.getJSONArray("tap_received"));
        long now=System.currentTimeMillis();
        JSONObject node=data.has("seed_hex")||watchMode()?nativeResult(new JSONObject().put("op","node_status")):new JSONObject();
        if(data.has("seed_hex")||watchMode()) result.put("node",node);
        connectionAdvisor.walletWaiting(now,data.getJSONObject("chain").optBoolean("running")?node.optLong("network_wait_ms",0):0);
        boolean vpn=tunnelState.optBoolean("enabled")||tunnelState.optBoolean("checking")||tunnelState.optBoolean("connected");
        JSONArray nearbyPeers=result.getJSONObject("nearby").optJSONArray("peers");
        String hint=connectionAdvisor.recommendation(now,hasInternet(),vpn,nearbyPeers!=null&&nearbyPeers.length()>0);
        result.put("network_help",new JSONObject().put("recommend_vpn",!hint.isEmpty()).put("issue",connectionAdvisor.issue(now)).put("id",hint.isEmpty()?"":connectionAdvisor.id(hint)));
        result.put("protection", tunnelState);
        try { result.put("recent_sends", freshRecentSends()); } catch (Exception unreadable) { result.put("recent_sends", new JSONArray()); }
        try { result.put("my_vpn", myVpnView()); if (vpnNotice != null) { result.getJSONObject("my_vpn").put("notice", vpnNotice); vpnNotice = null; } } catch (Exception unreadable) { }
        result.put("background_delivery", data.optBoolean("background_delivery",true) || data.optBoolean("protected_route"));
        result.put("delivery_running", DeliveryService.isRunning());
        result.put("security", AppLock.state(application));
        result.put("app_code", AppCode.state(application));
        result.put("allow_screenshots", application.getSharedPreferences("interface", MODE_PRIVATE).getBoolean("allow_screenshots", false));
        result.put("backup_saved", data.optLong("backup_saved_ms") > 0);
        result.put("storage_full", data.optBoolean("storage_full") || store.isFull());
        try { result.put("requests", requestRows()); } catch (Exception unreadable) { result.put("requests", new JSONArray()); }
        try { result.put("chat_requests_sent", sentRequestRows()).put("allow_chat_requests", data.optBoolean("allow_chat_requests", true)); } catch (Exception unreadable) { result.put("chat_requests_sent", new JSONArray()); }
        result.put("older_counts", data.optJSONObject("older_counts") == null ? new JSONObject() : data.getJSONObject("older_counts"));
        result.put("notifications_enabled", application.getSystemService(android.app.NotificationManager.class).areNotificationsEnabled());
        JSONObject unread = new JSONObject(), read = data.getJSONObject("read_messages"); JSONArray history = result.getJSONArray("messages"); String own = data.optJSONObject("profile") == null ? "" : data.getJSONObject("profile").getString("id");
        for (int i = 0; i < history.length(); i++) { JSONObject message = history.getJSONObject(i); String scope = message.getString("chat"); if (message.getString("id").equals(read.optString(scope))) unread.put(scope,0); else if (!message.getJSONObject("sender").getString("id").equals(own)) unread.put(scope, unread.optInt(scope) + 1); }
        result.put("unread", unread);
        result.put("connection", new JSONObject(data.optJSONObject("connection").toString()).put("checking", inboxBusy && !data.getJSONObject("connection").optBoolean("online")));
        return result.put("rooms", publicChatEnabled ? new JSONArray().put("parano1d") : new JSONArray());
    }
    private static void requireIdentity() throws Exception { if (!data.has("seed_hex")) throw new Exception("Create or restore your identity first"); }
    /** iOS "Watch an address": a saved public address with no master key. Its balance is verified like a wallet's; nothing can be sent. */
    /** False once the wallet key was erased (or never added): then there is nothing for the app lock to protect. */
    static boolean vaultInUse() { return store != null && store.vaultInUse(); }
    static boolean hasWalletKey() { return data == null || data.has("seed_hex") || data.has("watch_address"); }
    static boolean watchMode() { return data != null && !data.has("seed_hex") && data.has("watch_address"); }
    /** iOS Offline mode: no internet requests at all (relay, node, prices, artwork, explorer, mining, moderation). Nearby Bluetooth still works. */
    static boolean offline() { return data != null && data.optBoolean("offline_mode"); }
    /** Offline mode or App VPN is on right now (false while the wallet has not loaded; callers also keep the saved answer). */
    static boolean networkBlockedNow() { JSONObject loaded = data; return loaded != null && (loaded.optBoolean("offline_mode") || (loaded.optBoolean("protected_route") && !vpnDirect)); }
    private static final Set<String> OFFLINE_BLOCKED = new HashSet<>(java.util.Arrays.asList("sync", "payment_preview", "payment_send", "receipt_verify", "broadcast_preview", "broadcast_send",
        "asset_sync", "asset_send_prepare", "asset_send_approve", "asset_send_retry", "asset_reconcile", "asset_media", "asset_image", "usd_quote", "explorer_balance", "gift_card_held", "social_feed", "history_insights", "explorer_tx_body", "name_lookup", "explorer_tx",
        "mining_status", "mining_pair", "mining_command", "mining_tune", "moderation_refresh", "gift_check", "charge_create", "charge_check", "merch_balance", "gift_card_next", "gift_card_find", "app_store_link", "wallet_link_open", "wallet_link_accept"));
    /** The address Home, NFTs and the explorer estimate show: the wallet's, or the watched one. */
    /** iOS 225 "Into": a gift card may be claimed into any wallet or account on this phone (never a typed address). */
    static boolean ownWalletAddress(String address) throws Exception {
        if (address == null || address.isEmpty()) return false;
        if (address.equals(ownerAddress())) return true;
        if (!data.has("seed_hex") || data.optJSONArray("wallets") == null) return false;
        JSONArray wallets = WalletAccounts.wallets(data);
        for (int i = 0; i < wallets.length(); i++) {
            JSONArray accounts = wallets.getJSONObject(i).optJSONArray("accounts");
            if (accounts != null) for (int j = 0; j < accounts.length(); j++) if (address.equals(accounts.getJSONObject(j).optString("address"))) return true;
        }
        return false;
    }
    static String ownerAddress() throws Exception {
        if (data.has("seed_hex") && data.optJSONArray("wallets") != null) return WalletAccounts.activeAddress(data);
        return data.optJSONObject("profile") != null ? data.getJSONObject("profile").optString("address") : data.optString("watch_address", "");
    }
    /** The Gift Cards tab is in the internal edition until the owner approves it (iOS update 28 Nov). */
    /** The website's gift card design keys (gift-themes.js). */
    private static final String GIFT_DESIGNS = "christmas|holidays|newyear|birthday|thanks|congrats|love|present|halloween|graduation|shield|gold|neon|midnight|paper|noidblack|noidglow|arcade";
    /** The active wallet's root address: card numbers are counted per wallet. */
    private static String giftRoot() throws Exception {
        JSONObject wallet = WalletAccounts.active(data);
        return wallet != null ? wallet.getString("root") : deriveAccount(data.getString("seed_hex"), 0);
    }
    private android.content.SharedPreferences giftNumberStore() { return getSharedPreferences("gift_numbers", MODE_PRIVATE); }
    private static boolean giftAddressUsed(String address) throws Exception {
        try { return GiftCardKeys.used(explorerAddress(address)); }
        catch (Exception unavailable) { throw new Exception("Couldn't check the explorer for this wallet's card numbers. Check your connection and try again."); }
    }
    /** Scans card numbers 0… until GiftCardKeys.GAP unused in a row. → [lastUsed, found…]; found cards carry no key. */
    private static JSONObject giftScan(String seed, java.util.concurrent.ExecutorService pool) throws Exception {
        long lastUsed = -1; JSONArray found = new JSONArray();
        for (long start = 0; start <= 1000; start += 25) {
            java.util.List<java.util.concurrent.Future<JSONObject>> batch = new java.util.ArrayList<>();
            for (long n = start; n < start + 25; n++) {
                final long number = n;
                batch.add(pool.submit(() -> {
                    String address = deriveAccount(GiftCardKeys.keyHex(seed, number), 0);
                    JSONObject seen;
                    try { seen = explorerAddress(address); }
                    catch (Exception unavailable) { throw new Exception("Couldn't check the explorer for this wallet's card numbers. Check your connection and try again."); }
                    return new JSONObject().put("index", number).put("address", address).put("used", GiftCardKeys.used(seen)).put("balance_micronoid", seen.optString("balance_micronoid", "0"));
                }));
            }
            for (java.util.concurrent.Future<JSONObject> f : batch) {
                JSONObject r;
                try { r = f.get(60, TimeUnit.SECONDS); } catch (java.util.concurrent.ExecutionException failed) { throw failed.getCause() instanceof Exception ? (Exception) failed.getCause() : failed; }
                if (r.getBoolean("used")) { lastUsed = r.getLong("index"); found.put(r); }
            }
            if (GiftCardKeys.scanDone(start + 24, lastUsed)) break;
        }
        return new JSONObject().put("last_used", lastUsed).put("found", found);
    }
    private JSONObject giftNumbers(String op, JSONObject request, String seed, String root, JSONArray savedCards) throws Exception {
        android.content.SharedPreferences numbers = giftNumberStore();
        if (op.equals("gift_card_reclaim")) {
            long index = request.optLong("index", -1); String address = request.optString("address");
            if (!root.equals(request.optString("root"))) throw new Exception("Switch to the wallet that made this card first.");
            if (index < 0 || index > GiftCardKeys.MAX || !WalletKeys.validAddress(address)) throw new Exception("This card can't be taken back here.");
            confirmUser("share".equals(request.optString("purpose")) ? "Share this gift card again" : "Take back this gift card");
            String key = GiftCardKeys.keyHex(seed, index);
            if (!deriveAccount(key, 0).equals(address)) throw new Exception("This card wasn't made from this wallet.");
            return new JSONObject().put("key", key);
        }
        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(5);
        try {
            if (op.equals("gift_card_find")) {
                confirmUser("Find gift cards made from this wallet");
                JSONObject scan = giftScan(seed, pool);
                long start = GiftCardKeys.start(scan.getLong("last_used"));
                if (numbers.getLong(root, -1) < start) numbers.edit().putLong(root, start).apply();
                JSONArray waiting = new JSONArray(), found = scan.getJSONArray("found");
                for (int i = 0; i < found.length(); i++) {
                    JSONObject f = found.getJSONObject(i);
                    if (!"0".equals(f.optString("balance_micronoid", "0")) && !f.optString("balance_micronoid").isEmpty())
                        waiting.put(new JSONObject().put("index", f.getLong("index")).put("address", f.getString("address")).put("balance_micronoid", f.getString("balance_micronoid")));
                }
                return new JSONObject().put("cards", waiting).put("root", root);
            }
            // gift_card_next: this wallet's next unused card number; a phone that hasn't made cards for it scans first.
            confirmUser("Make a gift card");
            long index = numbers.getLong(root, -1);
            if (index < 0) index = GiftCardKeys.start(giftScan(seed, pool).getLong("last_used"));
            java.util.Set<String> known = new java.util.HashSet<>();
            for (int i = 0; i < savedCards.length(); i++) known.add(savedCards.getJSONObject(i).optString("address"));
            for (int tries = 0; tries < 30; tries++, index++) {
                String key = GiftCardKeys.keyHex(seed, index), address = deriveAccount(key, 0);
                if (!WalletKeys.validAddress(address)) throw new Exception("Couldn't make the card. Try again.");
                if (known.contains(address) || giftAddressUsed(address)) continue;
                numbers.edit().putLong(root, index + 1).apply();
                return new JSONObject().put("key", key).put("address", address).put("index", index).put("root", root);
            }
            throw new Exception("Couldn't find an unused card number. Try again later.");
        } finally { pool.shutdownNow(); }
    }
    /** The App Store edition's clean apps.apple.com page from Apple's public lookup, or null until it's live. */
    private String appStoreLink(boolean quiet) throws Exception {
        android.content.SharedPreferences links = getSharedPreferences("app_links", MODE_PRIVATE);
        String known = links.getString("app_store", null);
        if (known != null || quiet || offline()) return known;
        java.net.HttpURLConnection http = (java.net.HttpURLConnection) new java.net.URL("https://itunes.apple.com/lookup?bundleId=com.koajent.parano1d.wallet").openConnection();
        try {
            http.setInstanceFollowRedirects(false); http.setUseCaches(false); http.setConnectTimeout(8000); http.setReadTimeout(10000);
            if (http.getResponseCode() != 200) return null;
            java.io.ByteArrayOutputStream body = new java.io.ByteArrayOutputStream(); byte[] buffer = new byte[8192]; int n;
            try (java.io.InputStream in = http.getInputStream()) { while ((n = in.read(buffer)) > 0) { body.write(buffer, 0, n); if (body.size() > 256 * 1024) return null; } }
            JSONArray results = new JSONObject(body.toString(StandardCharsets.UTF_8.name())).optJSONArray("results");
            JSONObject first = results == null || results.length() == 0 ? null : results.optJSONObject(0);
            if (first == null || !"com.koajent.parano1d.wallet".equals(first.optString("bundleId")) || first.optLong("trackId") <= 0) return null;
            java.net.URI page = new java.net.URI(first.optString("trackViewUrl"));
            if (!"https".equals(page.getScheme()) || !"apps.apple.com".equals(page.getHost())) return null;
            String clean = new java.net.URI("https", "apps.apple.com", page.getPath(), null).toString();
            links.edit().putString("app_store", clean).apply();
            return clean;
        } catch (Exception unavailable) { return null; } finally { http.disconnect(); }
    }
    /** Gift Cards tab and paper wallets: both editions since iOS 221 (the official app has them too). */
    private static void requireGiftCards() throws Exception { }
    /** Wallet Link (website ↔ this wallet) is in the internal edition only, like iOS (store rule risk; owner, 7–8 Dec). */
    static final boolean WALLET_LINK = true; // both editions (owner, 9 Dec); swaps from websites stay refused (4200) on Android
    private static void requireWalletLink() throws Exception { if (!WALLET_LINK || WalletLinkHub.host == null) throw new Exception("Wallet Link isn't in this edition."); }
    static {
        if (WALLET_LINK) WalletLinkHub.host = new WalletLinkHub.Host() {
            public JSONObject data() { return data; }
            public void save() throws Exception { if (store != null && data != null) store.save(data); }
            public String address() throws Exception { return ownerAddress(); }
            public boolean networkOff() { return offline() || networkBlockedNow(); }
            public boolean ready() {
                MainActivity a = active.get();
                return data != null && a != null && a.appLock != null && !a.appLock.needsUnlock() && !networkOff() && (data.has("seed_hex") || watchMode());
            }
            public void changed() { try { chatWorker.execute(() -> { try { if (data != null) publishView(); } catch (Exception ignored) { } }); } catch (RuntimeException busy) { } }
        };
    }
    /** The merch gift card balance check stays out of the Play edition (owner: no merch card in the official app). */
    private static void requireMerchCheck() throws Exception { if (!BuildConfig.APPLICATION_ID.endsWith(".internal")) throw new Exception("Merch cards aren't in this edition."); }
    private static String clip(String text, int max) { String t = String.valueOf(text).replaceAll("[\\p{Cntrl}\\p{Cf}]", " ").trim(); return t.length() > max ? t.substring(0, max).trim() : t; }
    private static JSONArray giftCardList() throws Exception { JSONArray list = data.optJSONArray("gift_cards"); return list == null ? new JSONArray() : list; }
    private volatile boolean secretOnScreen;
    private android.webkit.WebView printView;
    private void printHtml(String html, String name) {
        if (isFinishing() || isDestroyed()) return;
        android.webkit.WebView view = new android.webkit.WebView(this);
        android.webkit.WebSettings settings = view.getSettings();
        settings.setJavaScriptEnabled(false); settings.setAllowFileAccess(false); settings.setAllowContentAccess(false); settings.setBlockNetworkLoads(true); settings.setBlockNetworkImage(true);
        printView = view; // kept until printing finishes
        view.setWebViewClient(new android.webkit.WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(android.webkit.WebView v, android.webkit.WebResourceRequest r) { return true; }
            @Override public void onPageFinished(android.webkit.WebView v, String url) {
                android.print.PrintManager printer = getSystemService(android.print.PrintManager.class);
                android.print.PrintAttributes attributes = new android.print.PrintAttributes.Builder().setMediaSize(android.print.PrintAttributes.MediaSize.NA_LETTER).build();
                printer.print(name, v.createPrintDocumentAdapter(name), attributes);
            }
        });
        view.loadDataWithBaseURL(null, html, "text/html", "UTF-8", null);
    }
    /** Removes everything this app keeps on the phone (files, preferences, databases, Keystore keys); Android then closes the app. */
    private void eraseEverythingNow() throws Exception {
        try { Mining.removeAll(application); } catch (Exception ignored) { } // unpair the mining computers first
        try { HomeWidgets.clear(application); } catch (Exception ignored) { }
        try { NodeSyncJob.schedule(application, false); } catch (Exception ignored) { }
        try { if (DeliveryService.isRunning()) application.stopService(new Intent(application, DeliveryService.class)); } catch (Exception ignored) { }
        android.app.ActivityManager manager = application.getSystemService(android.app.ActivityManager.class);
        if (manager == null || !manager.clearApplicationUserData()) throw new Exception("Android didn't allow the erase. Use Settings › Apps › Parano1d World Wallet › Storage › Clear storage.");
    }
    /** POST https://parano1dworld.com/api/chat/forget {identity, ts, sig}; 200 or 409 count as sent. Never throws. */
    private boolean sendForgetRequest() {
        try {
            if (offline() || data == null || !data.has("seed_hex")) return false;
            JSONObject auth = nativeResult(new JSONObject().put("op", "forget_auth").put("seed_hex", data.getString("seed_hex")).put("now_ms", System.currentTimeMillis()));
            JSONObject body = ForgetRequest.body(auth);
            java.net.HttpURLConnection http = (java.net.HttpURLConnection) new java.net.URL(ForgetRequest.URL).openConnection();
            try {
                http.setInstanceFollowRedirects(false); http.setUseCaches(false); http.setConnectTimeout(8000); http.setReadTimeout(15000);
                http.setRequestMethod("POST"); http.setDoOutput(true); http.setRequestProperty("Content-Type", "application/json"); http.setRequestProperty("Accept", "application/json");
                try (java.io.OutputStream out = http.getOutputStream()) { out.write(body.toString().getBytes(StandardCharsets.UTF_8)); }
                return ForgetRequest.accepted(http.getResponseCode());
            } finally { http.disconnect(); }
        } catch (Exception notSent) { return false; }
    }
    private static JSONObject merchBalance(String code) throws Exception {
        java.net.HttpURLConnection http = (java.net.HttpURLConnection) new java.net.URL("https://parano1dworld.com/api/store/credit-balance").openConnection();
        try {
            http.setInstanceFollowRedirects(false); http.setUseCaches(false); http.setConnectTimeout(8000); http.setReadTimeout(15000);
            http.setRequestMethod("POST"); http.setDoOutput(true); http.setRequestProperty("Content-Type", "application/json"); http.setRequestProperty("Accept", "application/json");
            try (java.io.OutputStream out = http.getOutputStream()) { out.write(new JSONObject().put("code", code).toString().getBytes(StandardCharsets.UTF_8)); }
            int status = http.getResponseCode();
            java.io.InputStream in = status >= 400 ? http.getErrorStream() : http.getInputStream();
            java.io.ByteArrayOutputStream body = new java.io.ByteArrayOutputStream(); byte[] buffer = new byte[4096]; int n;
            if (in != null) try (java.io.InputStream stream = in) { while ((n = stream.read(buffer)) > 0) { body.write(buffer, 0, n); if (body.size() > 64 * 1024) throw new Exception("The shop isn't answering. Try again later."); } }
            JSONObject json;
            try { json = new JSONObject(body.toString(StandardCharsets.UTF_8.name())); } catch (Exception notJson) { throw new Exception("The shop isn't answering. Try again later."); }
            long left = json.optLong("balanceCents", -1), issued = json.optLong("issuedCents", -1);
            if (status != 200 || !json.optBoolean("ok") || left < 0 || issued < 0) throw new Exception(clip(json.optString("error", "The shop couldn't check that card."), 200));
            return new JSONObject().put("code", code).put("left_cents", left).put("issued_cents", issued);
        } finally { http.disconnect(); }
    }
    private static String deriveAccount(String seedHex, int index) throws Exception {
        return nativeResult(new JSONObject().put("op", "account_address").put("seed_hex", seedHex).put("index", index)).getString("address");
    }
    // ---- Air-gapped cold wallet by QR (iOS 61 ColdWallet; frames in ColdQR, camera in ColdScanActivity) ----
    // Cold signer: a spare phone that holds the key and signs only while it has no network and Bluetooth is off, after
    // the wallet core's own payment review and a fresh unlock. Watcher: the everyday phone holds only the address,
    // plans with its own verified node, checks the signed answer is exactly the planned payment, and sends it.
    static final String COLD_FEE_CAP = "100000"; // 0.1 NOID, the same cap as Send
    private static volatile JSONObject coldPending, coldReview; private static volatile JSONArray coldAnswer;
    private static final ExecutorService coldWorker = new ThreadPoolExecutor(1, 1, 30, TimeUnit.SECONDS, new ArrayBlockingQueue<>(2), work -> new Thread(null, work, "parano1d-cold", 64L << 20));
    private static JSONObject cold() throws Exception { JSONObject c = data.optJSONObject("cold"); if (c == null) { c = new JSONObject(); data.put("cold", c); } return c; }
    /** True only when no network is active and Bluetooth is off (or absent). Fails closed. */
    /** Cold mode: this phone is the cold signer. */
    static boolean coldSignerMode() { try { return data != null && data.optJSONObject("cold") != null && "signer".equals(data.getJSONObject("cold").optString("role")); } catch (Exception unknown) { return false; } }
    static boolean coldOffline() { return ColdChecks.offline(coldNetworkUp(), coldBluetooth()); }
    /** iOS 92/290 (13 Dec): only a real link counts; a VPN tunnel with nothing under it is offline. Fails closed. */
    static boolean coldNetworkUp() {
        try {
            android.net.ConnectivityManager cm = application.getSystemService(android.net.ConnectivityManager.class);
            if (cm == null) return true;
            java.util.List<java.util.Set<Integer>> networks = new java.util.ArrayList<>();
            java.util.Set<android.net.Network> seen = new java.util.HashSet<>();
            android.net.Network active = cm.getActiveNetwork(); if (active != null) seen.add(active);
            seen.addAll(java.util.Arrays.asList(cm.getAllNetworks()));
            for (android.net.Network n : seen) {
                android.net.NetworkCapabilities caps = cm.getNetworkCapabilities(n);
                if (caps == null) { networks.add(null); continue; }
                java.util.Set<Integer> transports = new java.util.HashSet<>();
                for (int t = 0; t <= 12; t++) if (caps.hasTransport(t)) transports.add(t);
                networks.add(transports);
            }
            return ColdChecks.online(networks);
        } catch (Exception unsure) { return true; }
    }
    /** "off", "off_app" (on, but this app isn't allowed to use it: Android 12+ with Nearby devices refused), "on" or "unknown". */
    static String coldBluetooth() {
        try {
            android.bluetooth.BluetoothManager bm = application.getSystemService(android.bluetooth.BluetoothManager.class);
            android.bluetooth.BluetoothAdapter adapter = bm == null ? null : bm.getAdapter();
            if (adapter == null) return ColdChecks.bluetooth(false, null, false);
            Boolean enabled; try { enabled = adapter.isEnabled(); } catch (SecurityException refused) { enabled = null; }
            boolean allowed = android.os.Build.VERSION.SDK_INT < 31
                || application.checkSelfPermission("android.permission.BLUETOOTH_CONNECT") == android.content.pm.PackageManager.PERMISSION_GRANTED
                || application.checkSelfPermission("android.permission.BLUETOOTH_SCAN") == android.content.pm.PackageManager.PERMISSION_GRANTED
                || application.checkSelfPermission("android.permission.BLUETOOTH_ADVERTISE") == android.content.pm.PackageManager.PERMISSION_GRANTED;
            if (enabled == null && !allowed) return "off_app"; // the phone won't say, and this app can't use Bluetooth anyway
            return ColdChecks.bluetooth(true, enabled, allowed);
        } catch (Exception unsure) { return "unknown"; }
    }
    private static JSONObject coldView() {
        try {
            if (data == null) return new JSONObject();
            JSONObject c = cold(), out = new JSONObject().put("role", c.optString("role")).put("watched", c.optString("watched"));
            if (c.has("balance")) out.put("balance", c.getJSONObject("balance"));
            out.put("signed", c.optJSONArray("signed") == null ? new JSONArray() : c.getJSONArray("signed"));
            // Design §5.7: "You already signed this exact payment on <date>" (re-signing can't pay twice, but say so).
            JSONObject reviewing = coldReview; JSONArray signedList = c.optJSONArray("signed");
            if (reviewing != null && signedList != null) for (int i = 0; i < signedList.length(); i++)
                if (signedList.getJSONObject(i).optString("txid").equals(reviewing.getJSONObject("review").optString("txid"))) { out.put("already_signed_ms", signedList.getJSONObject(i).optLong("date_ms")); break; }
            boolean network = coldNetworkUp(); String bluetooth = coldBluetooth();
            out.put("network", network).put("bluetooth", bluetooth).put("offline", ColdChecks.offline(network, bluetooth)).put("sealed", store != null && store.sealed());
            // iOS 68 cold setup steps: live checks for the screen lock, the wallet and its paper backup.
            out.put("device_secure", AppLock.available(application)).put("has_wallet", data.has("seed_hex") && !watchMode()).put("backed_up", data.optLong("backup_verified_ms") > 0)
                .put("used_online", new File(application.getFilesDir(), "chain/accepted.json").isFile());
            if ("signer".equals(c.optString("role")) && data.has("seed_hex") && !watchMode()) {
                String own = ownerAddress(); out.put("address", own).put("address_frames", new JSONArray(ColdQR.frames(new JSONObject().put("v", 1).put("kind", "address").put("address", own).put("speaks", ColdQR.speaks()), "00000000")));
                out.put("backed_up", data.optLong("backup_verified_ms") > 0 || data.optLong("backup_saved_ms") > 0);
                out.put("used_online", new File(application.getFilesDir(), "chain/accepted.json").isFile());
            }
            if (coldPending != null) out.put("pending", coldPending);
            if (coldReview != null) out.put("review", coldReview.getJSONObject("review"));
            if (coldAnswer != null) out.put("answer", coldAnswer);
            return out;
        } catch (Exception broken) { return new JSONObject(); }
    }
    private void coldReply(String id, java.util.concurrent.Callable<JSONObject> work, boolean background) {
        Runnable run = () -> {
            try { JSONObject result = work.call(); if (!background) { reply(id, success(result)); return; } chatWorker.execute(() -> { try { reply(id, success(view().put("cold_result", result))); } catch (Exception e) { reply(id, failure(e)); } }); }
            catch (Exception failed) { reply(id, failure(failed)); }
        };
        if (!background) { run.run(); return; }
        try { coldWorker.execute(run); } catch (java.util.concurrent.RejectedExecutionException busy) { reply(id, failure(new Exception("The cold wallet is still working. Try again in a moment."))); }
    }
    private File translateRoot() { File root = new File(getFilesDir(), "tmodels"); //noinspection ResultOfMethodCallIgnored
        root.mkdirs(); return root; }
    private JSONObject translateManifest;
    private synchronized JSONObject translateManifest() throws Exception {
        if (translateManifest == null) try (InputStream input = getAssets().open("translate/models.json")) {
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream(); byte[] b = new byte[16384]; int n;
            while ((n = input.read(b)) >= 0) out.write(b, 0, n);
            translateManifest = TranslateModels.manifest(out.toString(StandardCharsets.UTF_8.name()));
        }
        return translateManifest;
    }
    /** On-device chat translation (TranslateModels). Message text is never sent anywhere; only language files are
     *  downloaded, after the person agrees, and only when the network is allowed. */
    private void translateOp(String id, String op, JSONObject request) {
        translateWorker.execute(() -> {
            try {
                JSONObject manifest = translateManifest(); File root = translateRoot();
                switch (op) {
                    case "translate_plan": {
                        String from = request.optString("from"), to = request.optString("to");
                        JSONArray route = TranslateModels.route(manifest, from, to), missing = new JSONArray();
                        JSONObject installed = TranslateModels.installed(root, manifest);
                        for (int i = 0; i < route.length(); i++) if (!installed.has(route.getString(i))) missing.put(route.getString(i));
                        reply(id, success(new JSONObject().put("from", TranslateModels.language(from)).put("to", TranslateModels.language(to)).put("route", route).put("missing", missing).put("bytes", TranslateModels.downloadSize(manifest, missing)).put("installed", installed)));
                        return;
                    }
                    case "translate_download": {
                        if (offline() || networkBlockedNow()) throw new Exception("Turn off Offline mode to download a language.");
                        JSONArray route = TranslateModels.route(manifest, request.optString("from"), request.optString("to"));
                        if (route.length() == 0) throw new Exception("This language pair isn't available.");
                        JSONObject installed = TranslateModels.installed(root, manifest); JSONArray missing = new JSONArray();
                        for (int i = 0; i < route.length(); i++) if (!installed.has(route.getString(i))) missing.put(route.getString(i));
                        long total = TranslateModels.downloadSize(manifest, missing); long[] done = {0};
                        for (int i = 0; i < missing.length(); i++) TranslateModels.download(root, manifest, missing.getString(i), null, done, total);
                        reply(id, success(new JSONObject().put("installed", TranslateModels.installed(root, manifest))));
                        return;
                    }
                    case "translate_detect": {
                        JSONObject out = new JSONObject();
                        String text = request.optString("text");
                        // Android's own language detector belongs to the phone maker, not to this app. In Parano1d
                        // (most private) mode the text isn't handed to it: the person picks the language instead.
                        JSONObject loaded = data;
                        boolean mostPrivate = loaded != null && loaded.optBoolean("paranoid_mode");
                        if (android.os.Build.VERSION.SDK_INT >= 29 && !text.isEmpty() && !mostPrivate) {
                            android.view.textclassifier.TextClassificationManager manager = getSystemService(android.view.textclassifier.TextClassificationManager.class);
                            if (manager != null) {
                                android.view.textclassifier.TextLanguage language = manager.getTextClassifier().detectLanguage(new android.view.textclassifier.TextLanguage.Request.Builder(text.length() > 2000 ? text.substring(0, 2000) : text).build());
                                if (language.getLocaleHypothesisCount() > 0) {
                                    android.icu.util.ULocale best = language.getLocale(0);
                                    out.put("language", TranslateModels.language(best.toLanguageTag())).put("confidence", language.getConfidenceScore(best));
                                }
                            }
                        }
                        reply(id, success(out));
                        return;
                    }
                    case "translate_languages": {
                        JSONArray from = new JSONArray(), to = new JSONArray();
                        for (java.util.Iterator<String> it = manifest.keys(); it.hasNext(); ) { String[] pair = it.next().split("_", -1); if (pair.length != 2) continue; from.put(pair[0]); to.put(pair[1]); }
                        reply(id, success(new JSONObject().put("from", from).put("to", to).put("installed", TranslateModels.installed(root, manifest))));
                        return;
                    }
                    case "translate_remove": {
                        // Everything downloaded goes, including sets an older version of the app fetched.
                        File[] all = root.listFiles();
                        if (all != null) for (File each : all) TranslateModels.deleteTree(each);
                        reply(id, success(new JSONObject().put("installed", new JSONObject())));
                        return;
                    }
                    default: throw new Exception("Unknown request");
                }
            } catch (Exception failed) { reply(id, failure(failed)); }
        });
    }

    private void coldOp(String id, String op, JSONObject request) throws Exception {
        JSONObject c = cold();
        switch (op) {
            case "cold_state": coldReply(id, MainActivity::view, false); return;
            case "cold_role": {
                String role = request.optString("role");
                if (!role.isEmpty() && !role.equals("watch") && !role.equals("signer")) throw new Exception("Unknown cold wallet role.");
                if (role.equals("signer")) {
                    if (!data.has("seed_hex") || watchMode()) throw new Exception("Create the wallet on this phone first, while it is offline.");
                    if (!coldOffline()) throw new Exception("To choose this, the phone must be offline: Airplane mode on, Wi-Fi and Bluetooth off.");
                }
                // Cold mode (iOS 65, design §7): leaving it needs the phone offline first; Offline mode then stays on.
                if ("signer".equals(c.optString("role")) && !role.equals("signer") && !coldOffline()) throw new Exception("Go offline first (Airplane mode on, Wi-Fi and Bluetooth off), then tap Stop.");
                c.put("role", role); if (!role.equals("watch")) { coldPending = null; } if (!role.equals("signer")) { coldReview = null; coldAnswer = null; }
                if (role.equals("signer")) { setOffline(true, false); runOnUiThread(() -> stopService(new Intent(this, NearbyService.class))); }
                store.save(data); coldReply(id, MainActivity::view, false); return;
            }
            case "cold_forget": c.remove("watched"); c.remove("balance"); c.remove("seal_hex"); c.put("role", ""); coldPending = null; store.save(data); coldReply(id, MainActivity::view, false); return;
            case "cold_cancel": coldPending = null; coldReview = null; coldAnswer = null; coldReply(id, MainActivity::view, false); return;
            case "cold_passphrase_set": {
                // iOS 68: required on a cold phone. It seals the wallet record a second time.
                if (!data.has("seed_hex") || watchMode()) throw new Exception("Create or restore the wallet on this phone first.");
                final String phrase = request.optString("passphrase");
                if (phrase.codePointCount(0, phrase.length()) < SecureStore.SEAL_MIN_LENGTH || phrase.length() > 1024) throw new Exception("At least 8 characters. A few random words is strongest.");
                coldReply(id, () -> { store.enableSeal(phrase, data); return view(); }, false); return;
            }
            case "cold_passphrase_remove": {
                if ("signer".equals(c.optString("role"))) throw new Exception("A cold phone keeps its key passphrase. Stop cold mode first.");
                final String phrase = request.optString("passphrase");
                coldReply(id, () -> { store.removeSeal(phrase, data); return view(); }, false); return;
            }
            case "cold_scan": {
                String scanId = request.getString("scan_id"), prompt = request.optString("prompt");
                if (!scanId.matches("[0-9]{1,12}")) throw new Exception("Scan again.");
                if (pendingScanId != null) throw new Exception("Finish the current scan first.");
                pendingScanId = scanId; pendingScanKind = "cold";
                runOnUiThread(() -> {
                    try { if (appLock.needsUnlock() || !visible) throw new Exception("Unlock"); startActivityForResult(new Intent(this, ColdScanActivity.class).putExtra(ColdScanActivity.PROMPT, prompt), COLD_SCAN_REQUEST); }
                    catch (Exception unavailable) { pendingScanId = null; pendingScanKind = null; try { deliverScan(new JSONObject().put("scan_id", scanId).put("error", "The camera could not be opened.")); } catch (Exception ignored) { } }
                });
                coldReply(id, () -> new JSONObject().put("started", true), false); return;
            }
            case "cold_watch_add": {
                byte[] body = android.util.Base64.decode(request.getString("body"), android.util.Base64.DEFAULT);
                if (ColdQR.newer(body)) throw new Exception(ColdQR.NEWER_NOTE);
                JSONObject message = ColdQR.message(body, "address");
                String address = message == null ? "" : message.optString("address");
                if (!WalletKeys.validAddress(address)) throw new Exception("That isn't a cold wallet address code.");
                JSONArray wallets = data.optJSONArray("wallets");
                if (address.equals(ownerAddress())) throw new Exception("That's a wallet on this phone, not a cold wallet.");
                c.put("watched", address).put("role", "watch").put("seal_hex", randomHex(32)).put("speaks", ColdQR.agreed(message.optJSONArray("speaks"))); c.remove("balance"); store.save(data);
                coldReply(id, MainActivity::view, false); return;
            }
            case "cold_balance": case "cold_prepare": {
                String watched = c.optString("watched");
                if (!WalletKeys.validAddress(watched)) throw new Exception("Scan the cold wallet's address first.");
                if (offline()) throw new Exception("This phone is in Offline mode. Go online to prepare and send.");
                final JSONObject settings = new JSONObject(data.getJSONObject("settings").toString());
                final boolean paranoid = data.optBoolean("paranoid_mode"); final String seal = c.optString("seal_hex");
                final File artifacts = new File(getFilesDir(), "artifacts"), chainDir = new File(getFilesDir(), "chain");
                if (op.equals("cold_balance")) {
                    coldReply(id, () -> {
                        JSONObject found = withEndpoints(settings, new JSONObject().put("op", "wallet_sync").put("artifacts", artifacts.getAbsolutePath()).put("data_dir", chainDir.getAbsolutePath())
                            .put("rpc", settings.optString("rpc")).put("seed_hex", seal).put("owner_address", watched).put("paranoid_mode", paranoid).put("view_prefix", "cold"));
                        if (found.has("balance")) chatWorker.execute(() -> { try { cold().put("balance", new JSONObject().put("amount", found.getString("balance")).put("height", found.optLong("balance_height", found.optLong("height"))).put("checked_ms", System.currentTimeMillis())); store.save(data); publishView(); } catch (Exception ignored) { } });
                        return found;
                    }, true);
                    return;
                }
                final String to = request.getString("to");
                // iOS 65: "Send everything" moves the whole balance minus the fee (to move savings to a new cold wallet).
                final boolean everything = request.optBoolean("all");
                final String amount = everything ? "" : request.getString("amount");
                if (!WalletKeys.validAddress(to)) throw new Exception("Enter a valid NOID address.");
                if (to.equals(watched)) throw new Exception("That's the cold wallet's own address.");
                final String typed = everything ? null : WalletKeys.micronoid(amount);
                final long verifiedHeight = data.getJSONObject("chain").optLong("height");
                coldReply(id, () -> {
                    JSONObject plan = withEndpoints(settings, new JSONObject().put("op", "payment_preview").put("artifacts", artifacts.getAbsolutePath()).put("data_dir", chainDir.getAbsolutePath())
                        .put("rpc", settings.optString("rpc")).put("seed_hex", seal).put("account_index", 0).put("owner_address", watched).put("paranoid_mode", paranoid).put("view_prefix", "cold")
                        .put("address", to).put(everything ? "send_max" : "amount", everything ? (Object) true : amount).put("online", true).put("use_cached", false));
                    String unsigned = plan.getString("unsigned_intent"), review = plan.getString("review_id"), chainId = plan.optString("chain_id");
                    String requested = WalletKeys.micronoid(plan.getString("amount"));
                    if (!plan.optString("to").equals(to) || plan.optBoolean("send_max") != everything || !everything && !requested.equals(typed) || new java.math.BigInteger(requested).signum() <= 0 || !chainId.matches("[0-9a-f]{64}"))
                        throw new Exception("Payment plan differs from your request.");
                    // Design §3e: the round trip to the cold phone needs time, so a period with under 10 minutes left isn't started.
                    if (plan.has("valid_through_height")) {
                        long height = Math.max(verifiedHeight, plan.optLong("height", plan.optLong("verified_height")));
                        long through = plan.getLong("valid_through_height");
                        if (height > 0 && (through <= height || (through - height) * 30 / 60 < 10))
                            throw new Exception("This payment period ends in under 10 minutes, too soon to sign on the cold phone. Try again after it ends.");
                    }
                    String fee = WalletKeys.micronoid(plan.getString("fee"));
                    JSONObject checked = AssetSend.wallet(new JSONObject().put("op", "payment_review").put("unsigned_intent", unsigned).put("review_id", review).put("owner", watched).put("to", to)
                        .put("amount_micronoid", requested).put("fee_micronoid", fee).put("maximum_fee_micronoid", COLD_FEE_CAP).put("chain_id", chainId).put("send_max", everything).put("using_saved_state", false), null);
                    String txid = checked.getString("txid"), session = ColdQR.newSession();
                    JSONObject message = new JSONObject().put("v", 1).put("kind", "request").put("session", session).put("owner", watched).put("to", to).put("amount", requested).put("fee", fee)
                        .put("unsigned", java.util.Base64.getEncoder().encodeToString(ColdQR.unhex(unsigned))).put("review", review).put("chain", chainId).put("max", everything);
                    if (plan.has("valid_through_height")) message.put("through", String.valueOf(plan.getLong("valid_through_height")));
                    java.util.List<String> frames = ColdQR.frames(message, session);
                    if (frames.isEmpty()) throw new Exception("This payment is too large for a QR code. Try a smaller amount first.");
                    JSONObject pending = new JSONObject().put("session", session).put("txid", txid).put("to", to).put("amount", requested).put("fee", fee).put("frames", new JSONArray(frames));
                    if (plan.has("valid_through_height")) pending.put("through", plan.getLong("valid_through_height"));
                    coldPending = pending;
                    return pending;
                }, true);
                return;
            }
            case "cold_send": {
                JSONObject pending = coldPending; String watched = c.optString("watched");
                byte[] answer = android.util.Base64.decode(request.getString("body"), android.util.Base64.DEFAULT);
                if (ColdQR.newer(answer)) throw new Exception(ColdQR.NEWER_NOTE);
                JSONObject message = ColdQR.message(answer, "signed");
                if (pending == null || message == null || !pending.getString("session").equals(message.optString("session")) || !pending.getString("txid").equals(message.optString("txid")))
                    throw new Exception("That isn't the signed answer for this payment. Nothing was sent.");
                byte[] bytes = java.util.Base64.getDecoder().decode(message.getString("intent"));
                if (bytes.length == 0 || bytes.length > 400_000) throw new Exception("That isn't the signed answer for this payment. Nothing was sent.");
                final String intent = ColdQR.hex(bytes), txid = pending.getString("txid");
                final JSONObject settings = new JSONObject(data.getJSONObject("settings").toString()); final boolean paranoid = data.optBoolean("paranoid_mode");
                coldReply(id, () -> {
                    JSONObject inspected = AssetSend.wallet(new JSONObject().put("op", "payment_inspect").put("intent_hex", intent), null);
                    if (!txid.equals(inspected.optString("txid")) || !watched.equals(inspected.optString("owner")) || !inspected.optBoolean("authorized"))
                        throw new Exception("The signed payment doesn't match what this phone prepared. Nothing was sent.");
                    withEndpoints(settings, new JSONObject().put("op", "broadcast_send").put("intent_hex", intent).put("txid", txid).put("rpc", settings.optString("rpc")).put("paranoid_mode", paranoid)
                        .put("artifacts", new File(application.getFilesDir(), "artifacts").getAbsolutePath()).put("data_dir", new File(application.getFilesDir(), "chain").getAbsolutePath()));
                    coldPending = null;
                    return new JSONObject().put("sent", txid);
                }, true);
                return;
            }
            case "cold_review": {
                if (!"signer".equals(c.optString("role"))) throw new Exception("This phone isn't the cold signer.");
                byte[] scanned = android.util.Base64.decode(request.getString("body"), android.util.Base64.DEFAULT);
                if (ColdQR.newer(scanned)) throw new Exception(ColdQR.NEWER_NOTE);
                JSONObject message = ColdQR.message(scanned, "request");
                String owner = ownerAddress();
                if (message == null || !owner.equals(message.optString("owner")) || !WalletKeys.validAddress(message.optString("to")) || !message.optString("amount").matches("[0-9]{1,20}")
                    || !message.optString("fee").matches("[0-9]{1,20}") || !message.optString("review").matches("[0-9a-f]{64}") || !message.optString("chain").matches("[0-9a-f]{64}") || !message.optString("session").matches("[0-9a-fA-F]{8}"))
                    throw new Exception("This isn't a payment request for this cold wallet. Nothing was signed.");
                byte[] unsigned = java.util.Base64.getDecoder().decode(message.getString("unsigned"));
                if (unsigned.length == 0 || unsigned.length > 400_000) throw new Exception("This isn't a payment request for this cold wallet. Nothing was signed.");
                // The owner is always this phone's wallet and the fee cap is always this app's, whatever the code says.
                JSONObject req = new JSONObject().put("op", "payment_review").put("unsigned_intent", ColdQR.hex(unsigned)).put("review_id", message.getString("review")).put("owner", owner)
                    .put("to", message.getString("to")).put("amount_micronoid", message.getString("amount")).put("fee_micronoid", message.getString("fee")).put("maximum_fee_micronoid", COLD_FEE_CAP)
                    .put("chain_id", message.getString("chain")).put("send_max", message.optBoolean("max")).put("using_saved_state", false);
                JSONObject checked = AssetSend.wallet(new JSONObject(req.toString()), null);
                if (!owner.equals(checked.optString("owner")) || !message.getString("review").equals(checked.optString("review_id"))) throw new Exception("The payment didn't pass this phone's checks. Nothing was signed.");
                coldReview = new JSONObject().put("request", req).put("review", checked).put("session", message.getString("session")); coldAnswer = null;
                coldReply(id, MainActivity::view, false); return;
            }
            case "cold_sign": {
                JSONObject reviewed = coldReview;
                if (reviewed == null || !"signer".equals(c.optString("role"))) throw new Exception("Scan a payment first.");
                if (!coldOffline()) throw new Exception("This phone isn't offline. Nothing was signed.");
                // iOS 68: the key passphrase is typed again before every cold signature.
                store.verifyPassphrase(request.optString("passphrase"));
                confirmUser("Approve this cold wallet payment");
                // Checked again after the unlock, right before the key is used.
                if (!coldOffline() || !ownerAddress().equals(reviewed.getJSONObject("request").getString("owner"))) throw new Exception("This phone isn't offline. Nothing was signed.");
                final JSONObject authorize = new JSONObject(reviewed.getJSONObject("request").toString()).put("op", "payment_authorize").put("offline_delivery", true)
                    .put("account_index", WalletAccounts.activeIndex(data)).put("journal_directory", new File(getFilesDir(), "cold-signed").getAbsolutePath());
                new File(getFilesDir(), "cold-signed").mkdirs();
                final byte[] secret = ColdQR.unhex(WalletAccounts.activeSeed(data));
                final String expected = reviewed.getJSONObject("review").getString("txid"), session = reviewed.getString("session");
                final JSONObject review = reviewed.getJSONObject("review");
                coldReply(id, () -> {
                    JSONObject authorized = AssetSend.wallet(authorize, secret);
                    if (!expected.equals(authorized.optString("txid")) || !authorized.has("intent_hex")) throw new Exception("The signed payment didn't match the review. Don't use it.");
                    JSONObject message = new JSONObject().put("v", 1).put("kind", "signed").put("session", session).put("txid", expected)
                        .put("intent", java.util.Base64.getEncoder().encodeToString(ColdQR.unhex(authorized.getString("intent_hex"))));
                    java.util.List<String> frames = ColdQR.frames(message, session);
                    if (frames.isEmpty()) throw new Exception("The signed payment is too large for a QR code. On your everyday phone, combine coins first, then try again.");
                    chatWorker.execute(() -> { try {
                        JSONArray signed = cold().optJSONArray("signed"); if (signed == null) { signed = new JSONArray(); cold().put("signed", signed); }
                        JSONArray next = new JSONArray().put(new JSONObject().put("txid", expected).put("to", review.optString("to")).put("amount", review.optString("amount_micronoid")).put("fee", review.optString("fee_micronoid")).put("date_ms", System.currentTimeMillis()));
                        for (int i = 0; i < signed.length() && next.length() < 50; i++) if (!signed.getJSONObject(i).optString("txid").equals(expected)) next.put(signed.getJSONObject(i));
                        cold().put("signed", next); store.save(data); publishView();
                    } catch (Exception ignored) { } });
                    coldAnswer = new JSONArray(frames); coldReview = null;
                    return new JSONObject().put("signed", expected);
                }, true);
                return;
            }
            default: throw new Exception("Unknown cold wallet action.");
        }
    }
    // ---- Mesh chain refresh over Bluetooth (iOS 68 protocol; MeshRefresh) ----
    private static volatile JSONObject meshState = new JSONObject();
    private static volatile MainActivity meshOwner;
    private static MeshRefresh meshRefresh;
    private static synchronized MeshRefresh meshRefresh() {
        if (meshRefresh == null) meshRefresh = new MeshRefresh(application, new MeshRefresh.Listener() {
            @Override public void changed(JSONObject mesh) { try { chatWorker.execute(() -> { meshState = mesh; try { publishView(); } catch (Exception ignored) { } }); } catch (RuntimeException busy) { meshState = mesh; } }
            @Override public void courier(byte[] body) {
                try {
                    File folder = new File(application.getCacheDir(), "mesh"); if (!folder.isDirectory() && !folder.mkdirs()) throw new Exception("No room for the update.");
                    File file = new File(folder, "incoming.bin");
                    java.nio.file.Files.write(file.toPath(), body);
                    meshInstall(file, 0);
                } catch (Exception failed) { meshRefresh.refused(failed.getMessage()); }
            }
            @Override public boolean export(JSONObject request) {
                java.util.concurrent.CompletableFuture<Boolean> answer = new java.util.concurrent.CompletableFuture<>();
                try { chatWorker.execute(() -> { try { answer.complete(meshExportStart(request)); } catch (Exception busy) { answer.complete(false); } }); }
                catch (RuntimeException busy) { return false; }
                try { return answer.get(10, TimeUnit.SECONDS); } catch (Exception slow) { return false; }
            }
        });
        return meshRefresh;
    }
    /** Helper: this phone exports a chain update for a nearby phone only while its owner allows it and it is idle. */
    private static boolean meshExportStart(JSONObject request) throws Exception {
        MainActivity owner = meshOwner;
        if (owner == null || !meshHelpAllowed(owner) || data.getJSONObject("chain").optBoolean("running") || pendingChain != null) return false;
        owner.startChainAction(null, new JSONObject().put("op", "mesh_export").put("mesh_request", request));
        return true;
    }
    /** Requester: install a received update on the chain worker (after any check already running; retried for a minute). */
    private static void meshInstall(File file, int attempt) {
        try {
            chatWorker.execute(() -> {
                MainActivity owner = meshOwner;
                try {
                    if (owner == null) throw new Exception("Open Parano1d to install the update.");
                    if (data.getJSONObject("chain").optBoolean("running") || pendingChain != null) {
                        if (attempt >= 20) throw new Exception("This phone was busy checking the chain. Ask the nearby phone again.");
                        deliveryTimer.postDelayed(() -> meshInstall(file, attempt + 1), 3000); return;
                    }
                    owner.startChainAction(null, new JSONObject().put("op", "mesh_install").put("courier_path", file.getAbsolutePath()));
                } catch (Exception failed) { file.delete(); meshRefresh().refused(failed.getMessage()); }
            });
        } catch (RuntimeException busy) { file.delete(); meshRefresh().refused("This phone is busy. Ask the nearby phone again."); }
    }
    /** iOS: helping runs only while its owner turned it on, online, unlocked, not in Parano1d mode and not a cold signer. */
    private static boolean meshHelpAllowed(MainActivity owner) {
        try {
            return data != null && data.optBoolean("mesh_help") && owner.nodeAllowed() && !offline() && !data.optBoolean("paranoid_mode") && !coldSignerMode() && !watchMode()
                && data.has("seed_hex") && data.getJSONObject("connection").optBoolean("online") && NearbyService.permitted(owner);
        } catch (Exception unknown) { return false; }
    }
    private void meshHelperTick() {
        if (meshRefresh == null && (data == null || !data.optBoolean("mesh_help"))) return;
        boolean allowed = meshHelpAllowed(this);
        if (allowed) meshOwner = this;
        meshRefresh().help(allowed);
    }
    // ---- Tap to pay over Bluetooth (TapPay) ----
    private static volatile JSONObject tapState = new JSONObject();
    /** iOS 75: the approval held for 60 seconds by "Approve and tap" (amount, times), or null. Never saved. */
    private static volatile JSONObject tapApproval;
    private static synchronized boolean useTapApproval() {
        JSONObject found = tapState == null ? null : tapState.optJSONObject("found");
        boolean ok = TapApproval.covers(tapApproval, found, data == null ? null : data.optJSONObject("pending_review"), System.currentTimeMillis());
        if (ok) tapApproval = null; // one payment only
        return ok;
    }
    private static TapPay tapPay;
    private static synchronized TapPay tapPay() {
        if (tapPay == null) tapPay = new TapPay(application, new TapPay.Listener() {
            @Override public void changed(JSONObject tap) { try { chatWorker.execute(() -> { tapState = tap; try { publishView(); } catch (Exception ignored) { } }); } catch (RuntimeException busy) { tapState = tap; } }
            @Override public String payment(JSONObject request, String intentHex) {
                java.util.concurrent.CompletableFuture<String> answer = new java.util.concurrent.CompletableFuture<>();
                try { chatWorker.execute(() -> { try { answer.complete(acceptTapPayment(request, intentHex)); } catch (Exception bad) { answer.complete(bad.getMessage() == null ? "That payment couldn't be checked." : bad.getMessage()); } }); }
                catch (RuntimeException busy) { return "This phone is busy. Hold the phones together again."; }
                try { return answer.get(15, TimeUnit.SECONDS); } catch (Exception slow) { return "Checking the payment took too long. Hold the phones together again."; }
            }
        });
        return tapPay;
    }
    private void requireTapPermission() throws Exception {
        if (NearbyService.permitted(this)) return;
        String[] needed = android.os.Build.VERSION.SDK_INT >= 31 ? new String[]{"android.permission.BLUETOOTH_SCAN", "android.permission.BLUETOOTH_CONNECT", "android.permission.BLUETOOTH_ADVERTISE"} : new String[]{"android.permission.ACCESS_FINE_LOCATION"};
        runOnUiThread(() -> requestPermissions(needed, 64));
        throw new Exception("Allow Nearby devices, then tap again.");
    }
    /** Receiver: the signed payment pays this wallet at least the requested amount. It is kept (never added to the
     *  balance), watched, and sent to the network when this phone is online. Runs on the chat worker. */
    private static String acceptTapPayment(JSONObject request, String intentHex) throws Exception {
        if (!request.optString("address").equals(ownerAddress())) return "This request is for another wallet.";
        JSONObject preview = core("broadcast_preview", new JSONObject().put("intent_hex", intentHex));
        java.math.BigInteger paid = java.math.BigInteger.ZERO; JSONArray outputs = preview.optJSONArray("outputs");
        for (int i = 0; outputs != null && i < outputs.length(); i++) if (outputs.getJSONObject(i).optString("address").equals(ownerAddress())) paid = paid.add(new java.math.BigInteger(outputs.getJSONObject(i).getString("amount_micronoid")));
        java.math.BigInteger asked = new java.math.BigInteger(WalletKeys.micronoid(request.getString("amount")));
        // iOS 75: an "any amount" request ("0") takes any payment above zero to this wallet; the amount actually paid is recorded.
        if (paid.signum() <= 0) return "This payment doesn't pay this wallet.";
        if (paid.compareTo(asked) < 0) return "That payment is less than you asked for. Nothing was accepted.";
        String txid = preview.getString("txid");
        JSONArray received = data.optJSONArray("tap_received"); if (received == null) { received = new JSONArray(); data.put("tap_received", received); }
        for (int i = 0; i < received.length(); i++) if (received.getJSONObject(i).optString("txid").equals(txid)) return null; // already have it
        while (received.length() >= 50) received.remove(0);
        JSONObject entry = new JSONObject().put("txid", txid).put("intent_hex", intentHex).put("amount_micronoid", paid.toString()).put("request_id", request.optString("request_id"))
            .put("received_ms", System.currentTimeMillis()).put("valid_through_height", preview.opt("valid_through_height"));
        boolean online = !offline() && data.optJSONObject("connection") != null && data.getJSONObject("connection").optBoolean("online");
        if (online) entry.put("online_ms", entry.getLong("received_ms"));
        received.put(entry);
        watch(txid, "wallet"); store.save(data);
        if (online) queueOwnBroadcast(entry);
        publishView();
        // Owner 20:31 CT: check again just after the 1-minute limit, so the shop is told while the payer is still there.
        Runnable check = () -> { try { chatWorker.execute(() -> { try { if (data != null) followTapPayments(false, System.currentTimeMillis()); } catch (Exception ignored) { } }); } catch (RuntimeException busy) { } };
        deliveryTimer.postDelayed(check, TapFollow.ONLINE_SEND_MS + 2_000L); deliveryTimer.postDelayed(check, TapFollow.IN_FLIGHT_MAX_MS + 2_000L);
        return null;
    }
    private static final java.util.Set<String> WATCH_OPS = new java.util.HashSet<>(java.util.Arrays.asList(
        "poll", "charge_create", "charge_check", "charge_status", "charge_end", "theme", "settings", "prefs_set", "watch_settings", "watch_settings_set", "app_lock", "allow_screenshots", "phone_security", "lock_now",
        "notification_settings", "open_link", "explorer_tx", "copy", "share", "crash_reports", "crash_delete", "crash_email", "report_email", "paranoid_mode", "vpn_help_seen", "auto_lock", "alerts_set", "offline_mode", "book_list", "book_save", "book_remove", "category_save"));
    private static JSONObject core(String op, JSONObject args) throws Exception {
        args.put("op", op);
        if (data.has("seed_hex")) args.put("seed_hex", data.getString("seed_hex"));
        args.put("now_ms", System.currentTimeMillis());
        return nativeResult(args);
    }
    private static final class NativeFailure extends Exception {
        final boolean network;
        NativeFailure(String message, boolean network) {super(message);this.network=network;}
    }
    private static boolean transportFailure(Throwable error) {
        for(Throwable cause=error;cause!=null;cause=cause.getCause()) {
            if(cause instanceof javax.net.ssl.SSLPeerUnverifiedException || cause instanceof java.security.cert.CertificateException || cause instanceof java.security.cert.CertPathValidatorException) return false;
        }
        for(int depth=0;error!=null&&depth<8;depth++,error=error.getCause()) {
            if(error instanceof NativeFailure && ((NativeFailure)error).network) return true;
            if(error instanceof java.net.SocketTimeoutException || error instanceof java.net.ConnectException || error instanceof java.net.UnknownHostException || error instanceof java.net.NoRouteToHostException) return true;
            if(error instanceof javax.net.ssl.SSLException) return true;
            if(error instanceof java.net.SocketException && String.valueOf(error.getMessage()).matches("(?i).*(reset|unreachable|timed out|refused).*")) return true;
        }
        return false;
    }
    private static boolean hasInternet() {
        if(data!=null&&data.optJSONObject("connection")!=null&&data.optJSONObject("connection").optBoolean("online")) return true;
        try {
            android.net.ConnectivityManager manager=application.getSystemService(android.net.ConnectivityManager.class);
            android.net.NetworkCapabilities caps=manager.getNetworkCapabilities(manager.getActiveNetwork());
            return caps!=null&&caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)&&caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED);
        } catch(Exception unavailable){return false;}
    }
    private static void logWalletMetrics(String label) {
        try {
            File file=new File(application.getFilesDir(),"chain/p2p-metrics.json");
            if(!file.isFile()||file.length()>16384)return;
            JSONObject metrics=new JSONObject(new String(java.nio.file.Files.readAllBytes(file.toPath()),StandardCharsets.UTF_8));
            JSONObject safe=new JSONObject();
            for(String key:new String[]{"height","bootstrap_live_slots","retained_wallet_slots","elapsed_ms","chain_check_ms","snapshot_ms","header_ms","origin_ms","proof_ms","proof_class","applied_blocks","cached_wallet_height","reused_wallet_view","rpc_requests","runtime_load_ms","resume_ms","discovery_ms","transfer_ms","data_before_proof"}) {
                Object value=metrics.opt(key);if(value instanceof Number||value instanceof Boolean)safe.put(key,value);
            }
            android.util.Log.i("Paramo1dWallet",label+": "+safe);
        }catch(Exception unavailable){}
    }
    private static JSONObject nativeResult(JSONObject args) throws Exception {
        JSONObject result = new JSONObject(NativeCore.call(args.toString()));
        if (!result.optBoolean("ok")) throw new NativeFailure(result.optString("error", "Native operation failed"),result.optBoolean("network_unavailable"));
        return result.getJSONObject("result");
    }
    private static String randomHex(int count) { byte[] bytes = new byte[count]; new SecureRandom().nextBytes(bytes); StringBuilder s = new StringBuilder(); for (byte b : bytes) s.append(String.format(java.util.Locale.ROOT, "%02x", b & 255)); return s.toString(); }

    /** iOS Wallets and accounts. Each change asks for the phone's screen lock, like iOS asks for Face ID or the passcode. */
    private JSONObject accounts(String op, JSONObject request) throws Exception {
        if (!data.has("seed_hex")) throw new Exception("Create or restore your wallet first.");
        WalletAccounts.ensure(data);
        String before = ownerAddress();
        String root = request.optString("root", data.optString("selected_root"));
        switch (op) {
            case "accounts_select": {
                confirmUser("Switch wallet account");
                if (pendingOutgoing().length() > 0) throw new Exception("A payment from this account is still waiting for confirmation. Switch accounts after it confirms or expires.");
                WalletAccounts.select(data, root, request.optInt("index", WalletAccounts.find(data, root).optInt("selected"))); break;
            }
            case "accounts_add": {
                confirmUser("Add a wallet under this master key");
                if (pendingOutgoing().length() > 0) throw new Exception("A payment from this account is still waiting for confirmation. Add an account after it confirms or expires.");
                // iOS 41/240 #30: look up the next 20 addresses of this key first (addresses only) and add any that were
                // used; a new empty wallet is made only if none were. A failed lookup counts as "not found"; Offline mode,
                // Parano1d mode and App VPN skip the lookup.
                if (!offline() && !data.optBoolean("paranoid_mode") && !tunnelState.optBoolean("enabled")) {
                    try { JSONObject found = scanAccounts(root, false); if (found.optInt("scan_found") > 0) return found.put("added_used", found.optInt("scan_found")); } catch (Exception notFound) { }
                }
                WalletAccounts.addAccount(data, MainActivity::deriveAccount); break;
            }
            case "accounts_rename_root": WalletAccounts.renameRoot(data, root, request.getString("name")); break;
            case "accounts_rename": WalletAccounts.renameAccount(data, root, request.getInt("index"), request.getString("name")); break;
            case "accounts_default": confirmUser("Set default wallet"); WalletAccounts.setDefault(data, root); break;
            case "accounts_move": WalletAccounts.move(data, root, request.getInt("by") < 0 ? -1 : 1); break;
            case "accounts_order": WalletAccounts.reorder(data, request.optJSONArray("roots")); break;
            case "accounts_hide": WalletAccounts.setHidden(data, root, request.getBoolean("hidden")); break;
            case "accounts_remove": confirmUser("Remove this saved account"); WalletAccounts.removeAccount(data, root, request.getInt("index")); break;
            case "accounts_remove_root": {
                confirmUser("Remove this wallet from this device");
                if (root.equals(data.optString("selected_root")) && pendingOutgoing().length() > 0) throw new Exception("A payment from this wallet is still waiting for confirmation. Remove it after the payment confirms or expires.");
                WalletAccounts.removeRoot(data, root); break;
            }
            case "accounts_scan": return scanAccounts(root, true);
            default: throw new Exception("Unknown wallet request.");
        }
        if (!before.equals(ownerAddress())) { data.put("chain", new JSONObject()); data.remove("pending_review"); clearWalletCaches(); nextNodeAttempt = 0; }
        store.save(data);
        return view();
    }
    /**
     * iOS WalletAddressBook: saved addresses (name, favourite, icon, category, linked contact) and contact categories,
     * kept per wallet (its first account's address) inside the encrypted store. 250 addresses, 30 categories.
     */
    private static final java.util.Set<String> CONTACT_ICONS = new java.util.HashSet<>(java.util.Arrays.asList("initials", "person.fill", "man", "woman", "cpu.fill", "laptopcomputer", "desktopcomputer", "iphone", "globe", "gamecontroller.fill", "building.2.fill", "house.fill"));
    private JSONObject addressBook(String op, JSONObject request) throws Exception {
        if (!data.has("seed_hex") && !watchMode()) throw new Exception("Unlock your wallet to use its address book.");
        String root = data.has("seed_hex") ? (WalletAccounts.active(data) == null ? ownerAddress() : WalletAccounts.active(data).getString("root")) : data.getString("watch_address");
        JSONObject books = data.optJSONObject("address_book"); if (books == null) { books = new JSONObject(); data.put("address_book", books); }
        JSONObject book = books.optJSONObject(root); if (book == null) { book = new JSONObject().put("entries", new JSONArray()).put("categories", new JSONArray()); books.put(root, book); }
        JSONArray entries = book.getJSONArray("entries"), categories = book.getJSONArray("categories");
        if (op.equals("book_save")) {
            String address = request.optString("address").trim(), name = request.optString("name").trim(), icon = request.optString("icon", "initials"), category = request.optString("category", "").trim();
            String contactId = request.optString("contact_id", "");
            if (!WalletKeys.validAddress(address) || name.isEmpty() || name.length() > 60 || !CONTACT_ICONS.contains(icon) || category.length() > 40 || contactId.length() > 128) throw new Exception("Enter a valid name, icon, category, and address.");
            JSONArray kept = new JSONArray(); String existingContact = "";
            for (int i = 0; i < entries.length(); i++) { JSONObject e = entries.getJSONObject(i); if (e.getString("address").equals(address)) existingContact = e.optString("contact_id"); else kept.put(e); }
            if (!existingContact.isEmpty() && !contactId.isEmpty() && !existingContact.equals(contactId)) throw new Exception("This address belongs to another contact. Remove it there before assigning it here.");
            if (kept.length() >= 250) throw new Exception("Address book is full.");
            kept.put(new JSONObject().put("address", address).put("name", name).put("favorite", request.optBoolean("favorite")).put("icon", icon).put("category", category).put("contact_id", contactId.isEmpty() ? existingContact : contactId));
            book.put("entries", kept); store.save(data);
        } else if (op.equals("book_remove")) {
            JSONArray kept = new JSONArray(); for (int i = 0; i < entries.length(); i++) if (!entries.getJSONObject(i).getString("address").equals(request.optString("address"))) kept.put(entries.getJSONObject(i));
            book.put("entries", kept); store.save(data);
        } else if (op.equals("category_save")) {
            String name = request.optString("name").trim(), icon = request.optString("icon", "initials");
            if (name.isEmpty() || name.length() > 40 || !CONTACT_ICONS.contains(icon)) throw new Exception("Enter a category name and icon.");
            JSONArray kept = new JSONArray(); for (int i = 0; i < categories.length(); i++) if (!categories.getJSONObject(i).getString("name").equals(name)) kept.put(categories.getJSONObject(i));
            if (kept.length() >= 30) throw new Exception("Too many categories.");
            kept.put(new JSONObject().put("name", name).put("icon", icon)); book.put("categories", kept); store.save(data);
        }
        return new JSONObject().put("entries", new JSONArray(book.getJSONArray("entries").toString())).put("categories", new JSONArray(book.getJSONArray("categories").toString()));
    }
    /** Outgoing payments of the current account that the chain hasn't confirmed yet (they reserve its coins). */
    private static JSONArray pendingOutgoing() throws Exception {
        JSONArray out = new JSONArray(), packets = data.getJSONArray("prepared_payments"), receipts = data.getJSONArray("receipts");
        for (int i = 0; i < packets.length(); i++) {
            JSONObject packet = packets.getJSONObject(i); if (packet.has("replaced_by") || packet.optBoolean("gift_claim")) continue;
            boolean done = false; for (int j = 0; j < receipts.length(); j++) if (receipts.getJSONObject(j).optBoolean("verified") && receipts.getJSONObject(j).optString("txid").equals(packet.optString("txid"))) done = true;
            long valid = packet.optLong("valid_through_height"), height = data.getJSONObject("chain").optLong("height");
            if (!done && (valid == 0 || height == 0 || height <= valid)) out.put(packet.optString("txid"));
        }
        return out;
    }
    /** "Find previously used accounts": 20 derived public addresses are checked on NOID Scan, never the key. */
    private JSONObject scanAccounts(String root, boolean confirm) throws Exception {
        if (offline()) throw new Exception("Offline mode is on. Turn it off in Settings › Network to connect.");
        if (data.optBoolean("paranoid_mode") || tunnelState.optBoolean("enabled")) throw new Exception("Scanning uses NOID Scan, so it's off in Parano1d mode and while App VPN is on.");
        if (confirm) confirmUser("Discover accounts from your master key");
        JSONObject wallet = WalletAccounts.find(data, root);
        String seed = WalletAccounts.seed(data, wallet);
        int start = wallet.optInt("scan_next", 0), found = 0;
        JSONArray accounts = wallet.getJSONArray("accounts");
        for (int index = start; index < start + 20 && index <= 100000; index++) {
            String address = deriveAccount(seed, index);
            boolean used;
            try { JSONObject seen = explorerBalance(address, false); used = !seen.optString("balance").matches("0\\.0+"); }
            catch (Exception unavailable) { if (index == start) throw new Exception("NOID Scan didn't answer. Try again later."); continue; }
            if (!used) continue;
            boolean listed = false; for (int i = 0; i < accounts.length(); i++) if (accounts.getJSONObject(i).getInt("index") == index) { accounts.getJSONObject(i).put("used", true); listed = true; }
            if (!listed && accounts.length() < WalletAccounts.MAX_ACCOUNTS) { accounts.put(new JSONObject().put("index", index).put("name", "Account " + (index + 1)).put("address", address).put("used", true)); found++; }
        }
        wallet.put("scan_next", start + 20);
        store.save(data);
        return view().put("scan_found", found).put("scan_range", (start + 1) + "–" + (start + 20));
    }
    private JSONObject addSeparateKey(String key, String name, boolean created) throws Exception {
        WalletAccounts.ensure(data);
        confirmUser(created ? "Create a separate wallet" : "Import a separate master key");
        if (pendingOutgoing().length() > 0) throw new Exception("A payment from this account is still waiting for confirmation. Add a wallet after it confirms or expires.");
        WalletAccounts.addKey(data, key, name, MainActivity::deriveAccount);
        data.put("chain", new JSONObject()); data.remove("pending_review"); clearWalletCaches(); nextNodeAttempt = 0;
        store.save(data);
        return view();
    }
    /** Same derivation as iOS: the master key is the identity seed; the wallet address is spend_secret(seed, 0). */
    private JSONObject createWallet(String key, String walletName) throws Exception {
        String label = walletName == null ? "" : walletName.trim();
        if (label.length() > 40) label = label.substring(0, 40);
        if (data.has("watch_address")) { data.remove("watch_address"); data.remove("watch_key"); data.put("chain", new JSONObject()); clearWalletCaches(); }
        data.put("seed_hex", key);
        JSONObject profile = core("profile", new JSONObject().put("name", "Parano1d user"));
        try { requireRestoreIdentity(profile.getJSONObject("contact").optString("address")); } catch (Exception other) { data.remove("seed_hex"); throw other; }
        data.put("profile", profile.getJSONObject("contact")).put("invite", profile.getString("invite")).put("profile_named", false);
        if (!label.isEmpty()) data.put("wallet_name", label);
        data.remove("wallets"); data.remove("selected_root"); data.remove("default_root"); WalletAccounts.ensure(data);
        if (AppCode.state(application).optBoolean("erased")) AppCode.reset(application); // after a lockout erase, set a new code
        store.save(data); SecureStore.restored(application); ensureDefaultDelivery(); askNotificationPermission();
        return view();
    }
    /** After "Forgot the key passphrase" only the same wallet may be restored on this phone (iOS 68). */
    private static void requireRestoreIdentity(String address) throws Exception {
        String required = SecureStore.restoreAddress(application);
        if (required.isEmpty() || required.equals(address)) return;
        String shown = required.length() > 16 ? required.substring(0, 10) + "…" + required.substring(required.length() - 6) : required;
        throw new Exception("This phone is waiting for the wallet whose key passphrase was forgotten (" + shown + "). Restore that wallet's recovery key here first.");
    }
    /** Online delivery on = the saved (or default) relays; off = no relays, so messages go only to nearby phones. */
    private static void setOnlineDelivery(boolean on) throws Exception {
        JSONObject settings = data.getJSONObject("settings");
        JSONArray relays = settings.optJSONArray("relays") == null ? new JSONArray() : settings.getJSONArray("relays");
        if (on) {
            if (relays.length() == 0) settings.put("relays", data.optJSONArray("saved_relays") != null && data.getJSONArray("saved_relays").length() > 0 ? data.getJSONArray("saved_relays") : new JSONArray().put("https://chat.parano1d.org"));
        } else {
            if (relays.length() > 0) data.put("saved_relays", relays);
            settings.put("relays", new JSONArray());
        }
    }
    /** The cached verified wallet view belongs to one address; drop it when the watched address or wallet changes. */
    private void clearWalletCaches() {
        File chain = new File(getFilesDir(), "chain");
        for (String name : new String[]{"wallet-view.json", "p2p-wallet.json"}) { File f = new File(chain, name); if (f.isFile() && !f.delete()) f.deleteOnExit(); }
        clearGiftView();
    }
    /** A gift card's checked view (gift_view) is only needed during that one check or claim. */
    private void clearGiftView() {
        File chain = new File(getFilesDir(), "chain");
        for (String name : new String[]{"gift-wallet-view.json", "gift-p2p-wallet.json"}) { File f = new File(chain, name); if (f.isFile() && !f.delete()) f.deleteOnExit(); }
    }
    private static final java.util.Map<String, JSONObject> INSIGHTS = new java.util.concurrent.ConcurrentHashMap<>();
    private static final java.util.Map<String, JSONObject> LISTING_OUTPUTS = new java.util.concurrent.ConcurrentHashMap<>();
    /** 17 Dec: rows from the explorer's address page with an insight each (see HistoryInsights). Display only. */
    static JSONObject historyInsights(String me, JSONArray listings) throws Exception {
        JSONObject page = explorerAddress(me);
        JSONArray history = page.optJSONObject("activity") == null ? null : page.getJSONObject("activity").optJSONArray("transactions");
        JSONArray rows = new JSONArray();
        int bodies = 0, lookups = 0;
        for (int i = 0; history != null && i < history.length() && i < 100; i++) {
            JSONObject h = history.optJSONObject(i);
            if (h == null) continue;
            String txid = h.optString("txid"), received = h.optString("address_received_micronoid"), spent = h.optString("address_spent_micronoid");
            if (!txid.matches("[0-9a-f]{64}") || !received.matches("[0-9]{1,18}") || !spent.matches("[0-9]{1,18}")) continue;
            JSONObject row = new JSONObject().put("txid", txid).put("height", h.optLong("height")).put("received_micro", received)
                .put("spent_micro", spent).put("coinbase", h.optBoolean("coinbase"));
            String with = h.optString("with");
            if (WalletKeys.validAddress(with) && !with.equals(me) && !with.equals(HistoryInsights.MARKET)) row.put("with", with);
            if (h.has("kind")) row.put("explorer_kind", h.optString("kind"));
            if (h.optDouble("timestamp", 0) > 0) row.put("timestamp", h.optDouble("timestamp")); // 23 Dec: the explorer's block time, shown until the phone reads the block
            String key = me + ":" + txid;
            JSONObject insight = INSIGHTS.get(key);
            // 19 Dec (kit 0115, as iOS 119): names rows (order, refund, fee share, name received) win over every other card,
            // but only when the money moved the way the kind says. Amounts from the row itself.
            JSONObject namesCard = NoidNames.historyCard(h.optString("kind"), h.optJSONObject("name_tx"), Long.parseLong(received), Long.parseLong(spent), h.optString("paid_micro", null));
            if (namesCard != null) insight = namesCard;
            if (insight == null && bodies < 12 && Long.parseLong(received) > 0) {
                bodies++;
                try {
                    JSONObject body = explorerJson("https://parano1dworld.com/api/explorer/tx?id=" + txid);
                    insight = HistoryInsights.classify(body, me, txid, Long.parseLong(received), Long.parseLong(spent), h.has("kind"));
                    if (insight != null) INSIGHTS.put(key, insight);
                } catch (Exception unavailable) { /* shown as a plain row; asked again next time */ }
            }
            // 18 Dec (kit 0112): an NFT this wallet bought, marked by the explorer and checked against the body and the
            // listing's own output (older than the purchase, in the purchase's listing-record input slot).
            if (insight == null && bodies < 12 && "nft_buy".equals(h.optString("kind")) && Long.parseLong(spent) > Long.parseLong(received)) {
                bodies++;
                try {
                    JSONObject body = explorerJson("https://parano1dworld.com/api/explorer/tx?id=" + txid);
                    JSONObject buy = HistoryInsights.classifyBuy(body, me, txid, Long.parseLong(received), Long.parseLong(spent), h.optJSONObject("nft_sale"));
                    if (buy != null) {
                        String root = buy.getString("listing_root");
                        JSONObject answer = LISTING_OUTPUTS.get(root);
                        if (answer == null && lookups < 10) { lookups++; try { answer = explorerJson("https://parano1dworld.com/api/explorer/output/" + root); LISTING_OUTPUTS.put(root, answer); } catch (Exception notIndexed) { answer = null; } }
                        if (!HistoryInsights.listingMatches(answer, root, buy.optLong("listing_slot", -1), buy.optLong("height", 0))) buy = null;
                    }
                    // A buy that doesn't check out stays a plain "Sent" row; it is asked again next time (the listing may not be indexed yet).
                    if (buy != null) { insight = buy; INSIGHTS.put(key, insight); }
                } catch (Exception unavailable) { /* shown as a plain row; asked again next time */ }
            }
            // 17 Dec (kit 0108): a sale of a listing this phone never saw takes its NFT from the explorer's nftSale, but only
            // when the seller is this wallet and the listing's output is the sale's listing-record input.
            JSONObject sale = h.optJSONObject("nft_sale");
            if (insight != null && "nft_sale".equals(insight.optString("kind")) && !insight.has("collection_id") && insight.has("listing_slot") && sale != null
                && me.equals(sale.optString("seller")) && insight.optString("price_micro").equals(sale.optString("ask_micro"))) {
                String root = sale.optString("listing_root");
                JSONObject answer = LISTING_OUTPUTS.get(root);
                if (answer == null && lookups < 10) { lookups++; try { answer = explorerJson("https://parano1dworld.com/api/explorer/output/" + root); LISTING_OUTPUTS.put(root, answer); } catch (Exception notIndexed) { answer = null; } }
                if (HistoryInsights.listingMatches(answer, root, insight.optLong("listing_slot", -1), insight.optLong("height", 0)))
                    insight.put("collection_id", sale.getString("collection_id")).put("serial", sale.getString("serial")).put("metadata_hash", sale.getString("metadata_hash")).put("listing_root", root);
            }
            if (insight != null && "nft_sale".equals(insight.optString("kind")) && !insight.has("collection_id") && insight.has("listing_slot")) {
                for (int j = 0; j < listings.length() && j < 300; j++) {
                    JSONObject l = listings.optJSONObject(j);
                    String root = l == null ? "" : l.optString("root");
                    if (!root.matches("[0-9a-f]{64}") || !insight.optString("price_micro").equals(l.optString("ask_micronoid"))) continue;
                    JSONObject answer = LISTING_OUTPUTS.get(root);
                    if (answer == null) {
                        if (lookups >= 10) continue;
                        lookups++;
                        try { answer = explorerJson("https://parano1dworld.com/api/explorer/output/" + root); LISTING_OUTPUTS.put(root, answer); }
                        catch (Exception notIndexed) { continue; }
                    }
                    if (HistoryInsights.listingMatches(answer, root, insight.optLong("listing_slot", -1), insight.optLong("height", 0))) {
                        for (String k : new String[]{"collection_id", "serial", "metadata_hash", "collection_hash"}) if (l.has(k)) insight.put(k, l.optString(k));
                        insight.put("listing_root", root);
                        break;
                    }
                }
            }
            if (insight != null && !insight.has("from") && row.has("with") && Long.parseLong(received) > Long.parseLong(spent)) insight.put("from", row.getString("with"));
            if (insight != null) row.put("insight", insight);
            rows.put(row);
        }
        // 17 Dec (iOS 115): "Your NFT sold" for sales the phone's own checks confirmed (WalletAlerts.nftSold decides).
        try { if (application != null) WalletAlerts.nftSold(application, me, rows, data.optJSONObject("chain") == null ? 0 : data.getJSONObject("chain").optLong("height"), true); } catch (Exception noAlert) { }
        return new JSONObject().put("address", me).put("rows", rows).put("fetched_ms", System.currentTimeMillis());
    }
    /** iOS 188 item 52 / ExplorerClient.address: display-only balance from the public explorer. Never cached to disk. */
    /** The public explorer's address page (balance and recent transactions). Never cached; off in Parano1d mode and with App VPN. */
    static JSONObject explorerAddress(String address) throws Exception {
        if (!WalletKeys.validAddress(address)) throw new Exception("Not a valid NOID address.");
        // iOS 218: the Parano1d World node's own index first (rig, or the Mac mini when the rig is down), then NOID Scan.
        // The answer always has NOID Scan's shape: address, balance_micronoid, activity.total and activity.transactions.
        try { JSONObject own = ExplorerMap.fromOwnExplorer(explorerJson("https://parano1dworld.com/api/explorer/address?id=" + address + "&page=1"), address); if (own != null) return own; }
        catch (Exception ownUnavailable) { /* NOID Scan next */ }
        JSONObject result;
        try { result = explorerJson("https://parano1d-scan.com/api/address/" + address); }
        catch (Exception unavailable) { throw new Exception("History sources aren't answering right now (Parano1d World node and NOID Scan). Try again later."); }
        if (!address.equals(result.optString("address"))) throw new Exception("Explorer returned a different address.");
        return result;
    }
    /** 15 Dec: this wallet's staking details, checked, saved, and any new fund payout alerted ("Staking reward received"). */
    private static JSONObject fetchStaking(String owner) throws Exception {
        JSONObject info = StakingInfo.combine(explorerJson(StakingInfo.PROGRAM_URL), explorerJson(StakingInfo.walletUrl(owner)), owner, System.currentTimeMillis());
        if (application != null) WalletAlerts.stakingRewards(application, owner, info, visible);
        lastStakingCheck = System.currentTimeMillis();
        return info;
    }
    private static volatile long lastStakingCheck;
    /** After the holdings load: every 30 minutes at most, only for a wallet that holds ONE stakes or has had fund payouts,
     *  and only where explorer lookups are allowed. Failures are silent (the stake card asks again when opened). */
    private static void refreshStakingQuietly(String owner, JSONObject holdings) {
        try {
            if (System.currentTimeMillis() - lastStakingCheck < 30 * 60_000L || data == null) return;
            if (data.optBoolean("paranoid_mode") || routeOn() || !privacyAllows("server_lookups")) return;
            boolean staking = WalletAlerts.rewardTxids(application, owner).length() > 0;
            JSONArray items = holdings == null ? null : holdings.optJSONArray("items");
            for (int i = 0; !staking && items != null && i < items.length(); i++) { JSONObject t = items.optJSONObject(i); if (t != null && WalletAlerts.ONE_ASSET.equals(t.optString("asset_id")) && t.optLong("unlock_height") > 0) staking = true; }
            if (staking) fetchStaking(owner);
        } catch (Exception ignored) { lastStakingCheck = System.currentTimeMillis(); }
    }
    /** 18 Dec (NOID Names): GET with the status code kept (404 means no holder); at most `limit` bytes. */
    private static Object[] nameFetch(String url, int limit) throws Exception {
        ParanoidNetwork.require(url);
        java.net.HttpURLConnection http = (java.net.HttpURLConnection) new java.net.URL(url).openConnection();
        try {
            http.setInstanceFollowRedirects(false); http.setUseCaches(false); http.setConnectTimeout(8000); http.setReadTimeout(10000);
            int code = http.getResponseCode();
            java.io.ByteArrayOutputStream body = new java.io.ByteArrayOutputStream(); byte[] buffer = new byte[8192]; int n;
            // 19 Dec: an error's own body is read too (capped at 64 KB), so a JSON "not registered" can be told from an HTML outage page.
            java.io.InputStream stream = code == 200 ? http.getInputStream() : http.getErrorStream();
            int cap = code == 200 ? limit : 64 * 1024;
            if (stream != null) try (java.io.InputStream in = stream) { while ((n = in.read(buffer)) > 0) { body.write(buffer, 0, n); if (body.size() > cap) { if (code == 200) throw new Exception("too large"); break; } } }
            return new Object[] { code, body.toByteArray() };
        } finally { http.disconnect(); }
    }
    static JSONObject nameLookup(String name, boolean pictures) throws Exception {
        final String unavailable = "Names can't be looked up right now. Try again shortly.";
        // 20 Dec: the old trust-on-first-use pin (it held the retired NOID Names collection) is dropped once.
        try { android.content.SharedPreferences old = application.getSharedPreferences("noid-names", android.content.Context.MODE_PRIVATE); if (old.contains("collection-v1")) old.edit().remove("collection-v1").apply(); } catch (Exception noPrefs) { }
        Object[] got;
        try { got = nameFetch("https://parano1dworld.com/api/names/" + name, 64 * 1024); } catch (Exception offline) { throw new Exception(unavailable); }
        if (NoidNames.resolverSaysNotFound((int) got[0], (byte[]) got[1])) throw new Exception("No one holds this name.");
        if ((int) got[0] != 200) throw new Exception(unavailable);
        JSONObject record;
        try { record = NoidNames.record(new JSONObject(NoidNames.utf8((byte[]) got[1])), name); }
        catch (Exception e) {
            if ("notfound".equals(e.getMessage())) throw new Exception("No one holds this name.");
            // 20 Dec: the collection is pinned in code (NoidNames.OFFICIAL_COLLECTION); retired and unknown ones are refused.
            if ("collection".equals(e.getMessage())) throw new Exception("This name isn't from the Parano1d Names collection. Nothing was filled in.");
            throw new Exception(unavailable);
        }
        if (record == null) throw new Exception(unavailable);
        JSONObject holdings;
        try { holdings = AssetIndex.verifiedHoldings(new java.io.File(application.getFilesDir(), "artifacts"), new java.io.File(application.getFilesDir(), "chain"), record.getString("holder")); }
        catch (Exception noState) { throw new Exception("This phone needs a verified chain before it can check names. Use the address, or try again after it syncs."); }
        if (!NoidNames.held(holdings.optJSONArray("items"), record)) throw new Exception("This name's holder couldn't be confirmed on the chain. Nothing was filled in.");
        record.put("height", holdings.optLong("height")).put("checked", true);
        // 20 Dec (handoff §3): the picture from Parano1d's media server first, then the names service's copy (this
        // collection's hashes only; the record is already the pinned collection). Shown only if its SHA-256 matches.
        if (pictures && record.has("image_hash")) {
            String hash = record.getString("image_hash");
            for (String url : new String[]{"https://tradedata.parano1d.org/images/" + hash + ".png", "https://parano1dworld.com/api/names/media/" + hash}) {
                try {
                    Object[] art = nameFetch(url, 4 * 1024 * 1024);
                    if ((int) art[0] == 200 && NoidNames.pictureMatches((byte[]) art[1], hash)) {
                        String thumb = AssetIndex.thumbnail((byte[]) art[1], 192);
                        if (!thumb.isEmpty()) { record.put("picture", thumb); break; }
                    }
                } catch (Exception noPicture) { }
            }
        }
        return record;
    }
    private static JSONObject explorerJson(String url) throws Exception {
        ParanoidNetwork.require(url); // iOS 61: no address or transaction lookups on servers in Parano1d mode
        java.net.HttpURLConnection http = (java.net.HttpURLConnection) new java.net.URL(url).openConnection();
        try {
            http.setInstanceFollowRedirects(false); http.setUseCaches(false); http.setConnectTimeout(8000); http.setReadTimeout(12000);
            http.setRequestProperty("Accept", "application/json");
            if (http.getResponseCode() != 200) throw new Exception("Explorer unavailable. Please try again later.");
            java.io.ByteArrayOutputStream body = new java.io.ByteArrayOutputStream(); byte[] buffer = new byte[8192]; int n;
            try (java.io.InputStream in = http.getInputStream()) { while ((n = in.read(buffer)) > 0) { body.write(buffer, 0, n); if (body.size() > 2 * 1024 * 1024) throw new Exception("Explorer response exceeded the limit."); } }
            return new JSONObject(body.toString(StandardCharsets.UTF_8.name()));
        } finally { http.disconnect(); }
    }
    /** The address's transactions from the explorer (iOS: result.activity.transactions). */
    /** iOS 226/31 ("take the whole balance, per transaction deduct pending, on finality drop it"): the block our node's
     *  index shows for each sent payment, so Home subtracts it from the verified balance exactly once. Display only;
     *  nothing is signed or accepted from it. At most once a minute, never in Parano1d mode or with App VPN. */
    private static long lastIndexCheck; private static volatile boolean indexChecking;
    static void indexPendingHeights() {
        try {
            long now = System.currentTimeMillis();
            if (data == null || indexChecking || receiptWorkPaused() || now - lastIndexCheck < 60_000 || offline() || data.optBoolean("paranoid_mode") || routeOn()) return;
            if (!data.has("seed_hex") || watchMode()) return;
            JSONArray packets = data.getJSONArray("prepared_payments"); boolean want = false;
            for (int i = 0; i < packets.length() && !want; i++) { JSONObject p = packets.getJSONObject(i); want = !p.has("indexed_height") && !p.has("replaced_by") && now - p.optLong("created_ms", now) < 6 * 3600_000L; }
            if (!want) return;
            lastIndexCheck = now; indexChecking = true;
            final String owner = ownerAddress();
            assetWorker.execute(() -> {
                JSONArray rows = null;
                try { rows = explorerHistory(owner); } catch (Exception ignored) { }
                final JSONArray found = rows;
                chatWorker.execute(() -> { try {
                    indexChecking = false;
                    if (found == null || data == null) return;
                    java.util.Map<String, Long> heights = new java.util.HashMap<>();
                    for (int i = 0; i < found.length(); i++) { JSONObject row = found.optJSONObject(i); if (row != null && row.optLong("height") > 0) heights.put(row.optString("txid"), row.optLong("height")); }
                    JSONArray list = data.getJSONArray("prepared_payments"); boolean changed = false;
                    for (int i = 0; i < list.length(); i++) { JSONObject p = list.getJSONObject(i); Long h = heights.get(p.optString("txid")); if (h != null && !p.has("indexed_height")) { p.put("indexed_height", h); changed = true; } }
                    if (changed) { store.save(data); publishView(); }
                } catch (Exception ignored) { indexChecking = false; } });
            });
        } catch (Exception ignored) { indexChecking = false; }
    }
    /** iOS 228/229: a sent payment whose window closed without a verified receipt is settled from this phone's verified
     *  coins (paramo1d `payment_outcome`, node proofs only): all its coins spent → completed; all still there → didn't go
     *  through. If another payment of this wallet used the same coins, it stays unknown and is never guessed. At most
     *  one payment per run and one check per payment every 30 minutes. Display only: reservations are unchanged. */
    /** iOS 230 source cross-check (Fast mode only, at most every 10 minutes after a verified balance): asks our node and
     *  the public Parano1d node which coins this wallet has. Read-only: every coin shown is still verified on this phone;
     *  this only catches a node that leaves coins out. Never in Parano1d mode or with App VPN. */
    private static volatile boolean crossChecking;
    static void crossCheckIfDue() {
        try {
            if (data == null || crossChecking || offline() || data.optBoolean("paranoid_mode") || routeOn()) return;
            if (data.getJSONObject("chain").optLong("height") == 0) return;
            final String owner = ownerAddress(); if (!WalletKeys.validAddress(owner)) return;
            JSONObject last = data.optJSONObject("source_check"); long now = System.currentTimeMillis();
            if (!ChainPolicy.crossCheckDue(last == null || !owner.equals(last.optString("owner")) ? 0 : last.optLong("at_ms"), last == null || last.optBoolean("agree", true), now)) return;
            crossChecking = true;
            assetWorker.execute(() -> {
                JSONObject found = null;
                try { found = AssetSend.node(new JSONObject().put("op", "source_crosscheck").put("owner", owner)); } catch (Exception ignored) { }
                final JSONObject result = found;
                chatWorker.execute(() -> { try {
                    crossChecking = false;
                    if (result == null || !result.optBoolean("checked") || data == null || !owner.equals(ownerAddress())) return;
                    data.put("source_check", new JSONObject().put("owner", owner).put("at_ms", System.currentTimeMillis()).put("agree", result.optBoolean("agree")).put("coins", result.optInt("coins")));
                    store.save(data); publishView();
                } catch (Exception ignored) { crossChecking = false; } });
            });
        } catch (Exception ignored) { crossChecking = false; }
    }
    /** iOS 233/236 #10 and 237 #23: after the open wallet's verified balance, the other wallets of the same master key
     *  are checked too (one at a time, each at most once a minute, up to 8), so a deposit to wallet 2 is noticed and
     *  alerted while wallet 1 is open, and the Wallets page shows their balances. Each one is verified on this phone the
     *  same way, with its own view files. Never in Parano1d mode (peers would see the wallets together), offline, with
     *  App VPN, or while a payment is being written or reviewed. */
    private static volatile boolean otherChecking;
    private static long totalMemory = -1;
    /** iOS 61: on a phone with ≤3.5 GB of memory, background refreshes wait while the first chain check runs. */
    static boolean lowMemoryFirstSync() {
        try {
            if (totalMemory < 0 && application != null) {
                android.app.ActivityManager.MemoryInfo info = new android.app.ActivityManager.MemoryInfo();
                ((android.app.ActivityManager) application.getSystemService(android.content.Context.ACTIVITY_SERVICE)).getMemoryInfo(info);
                totalMemory = info.totalMem;
            }
            JSONObject chain = data == null ? null : data.optJSONObject("chain");
            return ChainPolicy.lowMemoryFirstSync(totalMemory, chain == null ? 0 : chain.optLong("height"));
        } catch (Exception unknown) { return false; }
    }
    static void checkOtherWallets() {
        try {
            if (data == null || otherChecking || lowMemoryFirstSync() || watchMode() || !data.has("seed_hex") || offline() || data.optBoolean("paranoid_mode") || routeOn() || receiptWorkPaused()) return;
            JSONObject wallet = WalletAccounts.active(data); if (wallet == null) return;
            JSONArray accounts = wallet.optJSONArray("accounts"); if (accounts == null || accounts.length() < 2) return;
            JSONObject seen = data.optJSONObject("other_balances"); if (seen == null) { seen = new JSONObject(); data.put("other_balances", seen); }
            long now = System.currentTimeMillis(); String open = ownerAddress(); JSONObject pick = null; long oldest = Long.MAX_VALUE;
            for (int i = 0; i < accounts.length() && i < 9; i++) {
                JSONObject acc = accounts.getJSONObject(i); String address = acc.optString("address");
                if (address.equals(open) || !WalletKeys.validAddress(address)) continue;
                long checked = seen.optJSONObject(address) == null ? 0 : seen.getJSONObject(address).optLong("checked_ms");
                if (now - checked >= 60_000 && checked < oldest) { oldest = checked; pick = acc; }
            }
            if (pick == null) return;
            final String address = pick.getString("address"), name = pick.optString("name"); final int index = pick.optInt("index");
            final String seed = WalletAccounts.seed(data, wallet);
            final JSONObject settings = new JSONObject(data.getJSONObject("settings").toString());
            otherChecking = true;
            chainWorker.execute(() -> {
                JSONObject result = null;
                try {
                    File artifacts = new File(application.getFilesDir(), "artifacts"), chain = new File(application.getFilesDir(), "chain");
                    result = withEndpoints(settings, new JSONObject().put("op", "wallet_sync").put("artifacts", artifacts.getAbsolutePath()).put("data_dir", chain.getAbsolutePath())
                        .put("rpc", settings.optString("rpc")).put("seed_hex", seed).put("account_index", index).put("paranoid_mode", false).put("view_prefix", "other"));
                } catch (Exception notNow) { }
                final JSONObject found = result;
                chatWorker.execute(() -> { try {
                    otherChecking = false; if (data == null) return;
                    JSONObject all = data.optJSONObject("other_balances"); if (all == null) { all = new JSONObject(); data.put("other_balances", all); }
                    JSONObject entry = all.optJSONObject(address) == null ? new JSONObject() : all.getJSONObject(address);
                    entry.put("checked_ms", System.currentTimeMillis());
                    if (found != null && !found.optBoolean("deferred") && found.has("balance")) {
                        long height = found.optLong("balance_height", found.optLong("height"));
                        // A result from an older block than the last one seen for this wallet is ignored (iOS 237).
                        if (height >= entry.optLong("height")) {
                            entry.put("balance", found.optString("balance")).put("height", height);
                            WalletAlerts.observeBalance(application, address, name, found.optString("balance"), height, visible);
                        }
                    }
                    all.put(address, entry); store.save(data); publishView();
                } catch (Exception ignored) { otherChecking = false; } });
            });
        } catch (Exception ignored) { otherChecking = false; }
    }
    /** iOS 238 #25: with the app in the background, the background chain check also checks every wallet and alerts.
     *  NodeSyncJob runs without the master key, so this keeps only what that needs in its own encrypted file: the
     *  wallets' public addresses and names, the chain endpoints, and a random key that only seals the background
     *  check's own cached views. Empty (nothing checked) in Offline mode, Parano1d mode, with App VPN, or when no
     *  NOID received/sent alert is on. Runs on the chat worker. */
    private static SecureStore backgroundWatchStore;
    static SecureStore backgroundWatchStore(android.content.Context context) {
        if (backgroundWatchStore == null) backgroundWatchStore = new SecureStore(context.getApplicationContext(), "background-watch.pmc", 64 * 1024);
        return backgroundWatchStore;
    }
    static void saveBackgroundWatch() {
        try {
            if (data == null || application == null) return;
            boolean allowed = !offline() && !data.optBoolean("paranoid_mode") && !routeOn()
                && (WalletAlerts.on(application, WalletAlerts.BALANCE) || WalletAlerts.on(application, WalletAlerts.SENDS));
            JSONArray wallets = new JSONArray();
            if (allowed) {
                JSONObject wallet = data.has("seed_hex") ? WalletAccounts.active(data) : null;
                JSONArray accounts = wallet == null ? null : wallet.optJSONArray("accounts");
                if (accounts != null) {
                    for (int i = 0; i < accounts.length() && wallets.length() < 9; i++) {
                        JSONObject account = accounts.getJSONObject(i); String address = account.optString("address");
                        if (WalletKeys.validAddress(address)) wallets.put(new JSONObject().put("address", address).put("name", account.optString("name")));
                    }
                } else if (watchMode() && WalletKeys.validAddress(data.optString("watch_address"))) {
                    wallets.put(new JSONObject().put("address", data.getString("watch_address")).put("name", ""));
                }
            }
            JSONObject settings = data.getJSONObject("settings");
            JSONObject next = new JSONObject().put("wallets", wallets)
                .put("settings", new JSONObject().put("rpc", settings.optString("rpc")).put("rpc_backups", settings.optJSONArray("rpc_backups") == null ? new JSONArray() : settings.getJSONArray("rpc_backups")));
            SecureStore side = backgroundWatchStore(application);
            JSONObject old = readSide(side);
            String seal = old.optString("seal_hex");
            if (seal.length() != 64) seal = randomHex(32);
            JSONObject compare = new JSONObject(old.toString()); compare.remove("seal_hex");
            if (compare.toString().equals(next.toString()) && seal.equals(old.optString("seal_hex"))) return;
            side.save(next.put("seal_hex", seal));
        } catch (Exception ignored) { }
    }
    private static volatile boolean settling;
    static void settleExpiredPayments() {
        try {
            if (data == null || settling || receiptWorkPaused() || offline() || !data.has("seed_hex") || watchMode() || data.optBoolean("paranoid_mode")) return;
            long now = System.currentTimeMillis(), height = data.getJSONObject("chain").optLong("height");
            if (height == 0) return;
            JSONArray packets = data.getJSONArray("prepared_payments"), receipts = data.getJSONArray("receipts");
            for (int i = 0; i < packets.length(); i++) {
                JSONObject p = packets.getJSONObject(i);
                String outcome = p.optString("outcome");
                long valid = p.optLong("valid_through_height");
                JSONArray inputs = p.optJSONObject("reservation") == null ? null : p.getJSONObject("reservation").optJSONArray("inputs");
                if (outcome.equals("spent") || outcome.equals("unspent") || p.has("replaced_by") || p.optBoolean("gift_claim") || valid == 0 || inputs == null || inputs.length() == 0) continue;
                if (height <= valid + ChainPolicy.SETTLE_DEPTH || now - p.optLong("outcome_tried_ms") < 30 * 60_000L) continue;
                boolean verified = false; for (int j = 0; j < receipts.length(); j++) if (receipts.getJSONObject(j).optBoolean("verified") && receipts.getJSONObject(j).optString("txid").equals(p.optString("txid"))) verified = true;
                if (verified) continue;
                p.put("outcome_tried_ms", now);
                if (ChainPolicy.sharesCoins(p, packets)) { p.put("outcome", "unknown"); store.save(data); continue; }
                final String txid = p.getString("txid");
                final JSONObject args = new JSONObject().put("op", "payment_outcome").put("owner", p.optString("from", ownerAddress())).put("inputs", inputs).put("min_height", valid)
                    .put("artifacts", new File(application.getFilesDir(), "artifacts").getAbsolutePath()).put("data_dir", new File(application.getFilesDir(), "chain").getAbsolutePath());
                final JSONObject settings = new JSONObject(data.getJSONObject("settings").toString());
                settling = true; store.save(data);
                try {
                    chainWorker.execute(() -> {
                        JSONObject result = null; long began = android.os.SystemClock.elapsedRealtime();
                        try { result = withEndpoints(settings, args); SpeedHealth.record(application, "payment_outcome", android.os.SystemClock.elapsedRealtime() - began, true, result.optString("reason")); }
                        catch (Exception failed) { SpeedHealth.record(application, "payment_outcome", android.os.SystemClock.elapsedRealtime() - began, false, failed.getMessage()); }
                        final JSONObject found = result;
                        chatWorker.execute(() -> { try {
                            settling = false;
                            if (found == null || data == null) return;
                            JSONArray list = data.getJSONArray("prepared_payments");
                            for (int k = 0; k < list.length(); k++) if (list.getJSONObject(k).optString("txid").equals(txid))
                                list.getJSONObject(k).put("outcome", found.optString("outcome", "unknown")).put("outcome_height", found.optLong("checked_height"));
                            store.save(data); publishView();
                        } catch (Exception ignored) { settling = false; } });
                    });
                } catch (RuntimeException busy) { settling = false; }
                return;
            }
        } catch (Exception ignored) { settling = false; }
    }
    static JSONArray explorerHistory(String address) throws Exception {
        JSONObject activity = explorerAddress(address).optJSONObject("activity");
        JSONArray rows = activity == null ? null : activity.optJSONArray("transactions");
        if (rows == null) throw new Exception("Couldn't read this address's history. Try again in a moment.");
        return rows;
    }
    static JSONObject explorerBalance(String address, boolean blocked) throws Exception {
        if (blocked) throw new Exception("Explorer estimate is off in Parano1d mode and while App VPN is on.");
        JSONObject result = explorerAddress(address);
        String raw = result.optString("balance_micronoid", "");
        if (!raw.matches("[0-9]{1,20}")) throw new Exception("Explorer balance unavailable.");
        java.math.BigInteger micro = new java.math.BigInteger(raw), million = java.math.BigInteger.valueOf(1_000_000);
        java.math.BigInteger[] parts = micro.divideAndRemainder(million);
        return new JSONObject().put("address", address).put("balance", parts[0] + "." + String.format(java.util.Locale.ROOT, "%06d", parts[1].intValue())).put("fetched_ms", System.currentTimeMillis());
    }

    private Object handle(JSONObject request) throws Exception {
        String op = request.getString("op");
        if (op.equals("boot") && AppCode.erasePending(application)) AppCode.completePendingErase(application, this::eraseLocalWalletKey);
        if (op.equals("boot") && data.has("seed_hex")) {
            WalletAccounts.ensure(data);
            if (WalletAccounts.openAtLaunch(data)) { data.put("chain", new JSONObject()); clearWalletCaches(); }
            store.save(data);
        }
        if (op.equals("boot")) { if (data.has("seed_hex") && !offline()) NodeSyncJob.schedule(application, data.optJSONObject("prefs") == null || data.getJSONObject("prefs").optBoolean("background_node", true)); runOnUiThread(() -> applySystemTheme(data.optJSONObject("settings").optString("theme", "system"))); if(data.has("seed_hex")) { ensureDefaultDelivery(); if(data.optBoolean("background_delivery",true) || data.optBoolean("protected_route")) askNotificationPermission(); } return view(); }
        if (op.equals("create_identity")) {
            if (data.has("seed_hex")) throw new Exception("An identity already exists");
            requireRestoreIdentity("");
            String name = request.getString("name").trim(); if (name.isEmpty() || name.length() > 40) throw new Exception("Enter a display name");
            data.put("seed_hex", randomHex(32)); JSONObject profile = core("profile", new JSONObject().put("name", name));
            data.put("profile", profile.getJSONObject("contact")).put("invite", profile.getString("invite")); store.save(data); ensureDefaultDelivery(); askNotificationPermission(); return view();
        }
        // ---- Wallet setup (iOS WalletSetupView, the design notes) ----
        if (op.equals("wallet_create_begin")) {
            if (data.has("seed_hex") && !request.optBoolean("separate")) throw new Exception("A wallet already exists on this phone");
            if (pendingCreateKey == null || System.currentTimeMillis() - pendingCreateMs > 2 * 60 * 60 * 1000L) { pendingCreateKey = randomHex(32); pendingCreateMs = System.currentTimeMillis(); }
            return new JSONObject().put("key_hex", pendingCreateKey);
        }
        if (op.equals("wallet_create_cancel")) { pendingCreateKey = null; return new JSONObject().put("cancelled", true); }
        if (op.equals("wallet_create_finish")) {
            if (data.has("seed_hex") && !request.optBoolean("separate")) throw new Exception("A wallet already exists on this phone");
            if (pendingCreateKey == null) throw new Exception("Start again: the new key was cleared.");
            String entered = WalletKeys.masterKey(request.optString("key_hex"));
            if (!java.security.MessageDigest.isEqual(entered.getBytes(StandardCharsets.US_ASCII), pendingCreateKey.getBytes(StandardCharsets.US_ASCII))) throw new Exception("That doesn't match the key you wrote down. Check each group and try again.");
            String key = pendingCreateKey; pendingCreateKey = null;
            if (request.optBoolean("separate")) return addSeparateKey(key, request.optString("wallet_name"), true);
            return createWallet(key, request.optString("wallet_name"));
        }
        if (op.equals("wallet_import")) {
            if (data.has("seed_hex") && request.optBoolean("separate")) { String key = WalletKeys.masterKey(request.optString("key_hex")); pendingCreateKey = null; return addSeparateKey(key, request.optString("wallet_name"), false); }
            if (data.has("seed_hex")) throw new Exception("A wallet already exists on this phone");
            String key = WalletKeys.masterKey(request.optString("key_hex"));
            pendingCreateKey = null;
            return createWallet(key, request.optString("wallet_name"));
        }
        if (op.equals("watch_start")) {
            if (data.has("seed_hex")) throw new Exception("A wallet is active on this phone. Its address can't be replaced by a watch address.");
            requireRestoreIdentity("");
            String address = request.optString("address").trim();
            if (!WalletKeys.validAddress(address)) throw new Exception("Enter a valid Parano1d address, including its checksum.");
            if (!address.equals(data.optString("watch_address"))) { data.put("chain", new JSONObject()); clearWalletCaches(); }
            data.put("watch_address", address); if (!data.has("watch_key")) data.put("watch_key", randomHex(32));
            store.save(data); nextNodeAttempt = 0; return view();
        }
        if (op.equals("watch_stop")) {
            if (data.has("seed_hex")) throw new Exception("No watched address");
            data.remove("watch_address"); data.remove("watch_key"); data.put("chain", new JSONObject()); clearWalletCaches(); store.save(data); return view();
        }
        if (op.equals("backup_restore")) {
            if (data.has("seed_hex")) throw new Exception("Restore on an empty installation to preserve your current identity");
            JSONObject result = nativeResult(new JSONObject(request.toString()).put("op", "backup_decrypt"));
            JSONObject restored = result.getJSONObject("data");
            JSONObject profile = nativeResult(new JSONObject().put("op", "profile").put("seed_hex", restored.getString("seed_hex")).put("name", restored.getJSONObject("profile").getString("name")));
            if (!profile.getJSONObject("contact").getString("id").equals(restored.getJSONObject("profile").getString("id"))) throw new Exception("Backup identity does not match");
            requireRestoreIdentity(profile.getJSONObject("contact").optString("address"));
            restored.remove("tunnel_config"); restored.put("protected_route", false);
            data = restored; initializeFields();
            WalletAccounts.ensure(data); // a backup keeps its separate wallets and accounts
            if (AppCode.erased(application)) AppCode.reset(application); // after a lockout erase, set a new code
            store.save(data); SecureStore.restored(application); ensureDefaultDelivery(); askNotificationPermission(); return view();
        }
        if (op.equals("backup_restore_file")) {
            if (data.has("seed_hex")) throw new Exception("Restore on an empty installation");
            pendingRestorePassword = request.getString("password");
            if (pendingRestorePassword.length() < 12) throw new Exception("Enter the backup password");
            runOnUiThread(() -> { backupPickerActive = true; startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("application/json"), 41); });
            return new JSONObject().put("selecting", true);
        }
        if (op.startsWith("move_") || op.equals("scan_qr") && "move".equals(request.optString("kind"))) return moveOp(op, request);
        if (watchMode()) { if (!WATCH_OPS.contains(op)) throw new Exception("This is a watch-only address, so it can't send, sign or chat. Add its master key to use it fully."); }
        else requireIdentity();
        switch (op) {
            case "app_lock": AppLock.setEnabled(this, request.getBoolean("enabled")); return view();
            case "auto_lock": AppLock.setAwaySeconds(this, request.getInt("seconds")); return view();
            case "app_code_set": {
                // iOS AppCodeSetupView. Changing an existing code first asks for the phone's screen lock or the current code's unlock.
                if (!data.has("seed_hex")) throw new Exception("Create or restore your wallet first.");
                if (AppCode.isSet(this)) confirmUser("Change app code");
                String newCode = request.getString("code");
                AppCode.validate(request.getString("kind"), newCode);
                // Build 170: the vault's app-code key follows the new code; the old one is put back if saving the code fails.
                byte[] previousWrap = store.codeWrapBytes();
                if (store.vaultOpen()) store.rewrapCode(newCode);
                try { AppCode.configure(this, request.getString("kind"), newCode); }
                catch (Exception failed) { store.restoreCodeWrap(previousWrap); throw failed; }
                if (!store.vaultInUse()) { String notMoved = openVaultWithCode(newCode); if (notMoved != null) android.util.Log.w("Paramo1dWallet", "Vault move not done yet"); }
                return view();
            }
            case "erase_everything": {
                // Owner 7 Dec: delete everything this app keeps on this phone (wallets and keys, chats, contacts,
                // settings, Keystore keys), like clearing the app's storage. Funds stay on-chain; only the recovery key
                // brings the wallet back. Never while a payment may be unsettled, and only after a fresh approval.
                if (!"DELETE".equals(request.optString("confirm"))) throw new Exception("Type DELETE to confirm.");
                if (store != null && store.unsettledPayment(System.currentTimeMillis()) || !sendingPayments.isEmpty())
                    throw new Exception("A payment from this wallet may not have settled yet. Try again after it has confirmed or expired.");
                confirmUser("Delete everything from this phone");
                // iOS 73: one signed request to hide this identity's public posts (and drop its instant alerts), sent
                // before the keys are deleted. Whatever the answer, the erase still happens.
                boolean forgetSent = !request.optBoolean("forget") || sendForgetRequest();
                if (!forgetSent) {
                    // Android closes the app when it erases, so the "could not be sent" line is shown first.
                    final java.util.concurrent.CountDownLatch seen = new java.util.concurrent.CountDownLatch(1);
                    runOnUiThread(() -> new android.app.AlertDialog.Builder(this).setTitle(I18n.t("Posts not hidden"))
                        .setMessage(I18n.t(ForgetRequest.NOT_SENT)).setCancelable(false)
                        .setPositiveButton(I18n.t("Delete everything"), (dialog, which) -> seen.countDown()).show());
                    seen.await(10, java.util.concurrent.TimeUnit.MINUTES);
                }
                eraseEverythingNow();
                return new JSONObject().put("erased", true).put("forget_sent", forgetSent);
            }
            case "app_code_erase": {
                if (request.getBoolean("enabled")) confirmUser("Enable erase after 10 wrong entries");
                AppCode.setErase(this, request.getBoolean("enabled")); return view();
            }
            case "alerts_set": WalletAlerts.set(this, request); return view();
            case "book_list": case "book_save": case "book_remove": case "category_save": return addressBook(op, request);
            case "wallet_key_reveal": {
                // iOS "Master key and backup": shown only after the phone's screen lock, for the selected wallet.
                if (!data.has("seed_hex")) throw new Exception("Create or restore your wallet first.");
                confirmUser("View your master key");
                WalletAccounts.ensure(data);
                return new JSONObject().put("key_hex", WalletAccounts.activeSeed(data)).put("address", WalletAccounts.active(data) == null ? ownerAddress() : WalletAccounts.active(data).getString("root"));
            }
            case "wallet_key_check": {
                if (!data.has("seed_hex")) throw new Exception("Create or restore your wallet first.");
                String entered = WalletKeys.masterKey(request.optString("key_hex"));
                if (!java.security.MessageDigest.isEqual(entered.getBytes(StandardCharsets.US_ASCII), WalletAccounts.activeSeed(data).getBytes(StandardCharsets.US_ASCII))) throw new Exception("That doesn't match this wallet's key. Check each group and try again.");
                data.put("backup_verified_ms", System.currentTimeMillis()); store.save(data);
                return view();
            }
            case "accounts_select": case "accounts_add": case "accounts_rename_root": case "accounts_rename": case "accounts_default": case "accounts_move": case "accounts_order":
            case "accounts_hide": case "accounts_remove_root": case "accounts_remove": case "accounts_scan": return accounts(op, request);
            case "charge_status": {
                if (MerchantCharge.stale(data.optJSONObject("merchant_charge"))) { data.remove("merchant_charge"); store.save(data); }
                return MerchantCharge.view(data.optJSONObject("merchant_charge"), ownerAddress(), null);
            }
            case "charge_end": { data.remove("merchant_charge"); store.save(data); return new JSONObject().put("charge", JSONObject.NULL); }
            case "paste_address": {
                // Quick Send's Paste: reads the clipboard only on this tap, and returns only a valid Parano1d address.
                CharSequence[] text = new CharSequence[1];
                java.util.concurrent.CountDownLatch done = new java.util.concurrent.CountDownLatch(1);
                runOnUiThread(() -> { try { ClipboardManager clipboard = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE); ClipData clip = clipboard.getPrimaryClip();
                    if (clip != null && clip.getItemCount() > 0) text[0] = clip.getItemAt(0).coerceToText(this); } catch (Exception ignored) { } finally { done.countDown(); } });
                done.await(2, java.util.concurrent.TimeUnit.SECONDS);
                String pasted = text[0] == null ? "" : text[0].toString().trim();
                JSONObject pastedLink = PaymentLinks.parse(pasted);
                if (pastedLink != null) return new JSONObject().put("address", pastedLink.getString("to")).put("amount", pastedLink.optString("amount")).put("label", pastedLink.optString("label"));
                if (pasted.startsWith("parano1d:")) pasted = pasted.substring(9).split("\\?")[0];
                if (!WalletKeys.validAddress(pasted)) throw new Exception("Clipboard does not contain a valid Parano1d address.");
                return new JSONObject().put("address", pasted);
            }
            case "offline_mode": { if (!request.getBoolean("enabled") && coldSignerMode()) throw new Exception("This phone is a cold signer. Stop cold mode first."); setOffline(request.getBoolean("enabled"), false); return view(); }
            case "online_delivery": {
                // Settings → Chat → Online message delivery. Off = nearby-only; the user's choice is kept.
                boolean on = request.getBoolean("enabled");
                data.put("online_delivery", on); setOnlineDelivery(on); connectionGeneration++; nextInboxAttempt = 0; store.save(data); return view();
            }
            case "profile_name": {
                // The display name is asked the first time Chat opens (wallet setup no longer asks for it).
                String name = request.getString("name").trim(); if (name.isEmpty() || name.length() > 40) throw new Exception("Enter a display name (up to 40 characters)");
                JSONObject profile = core("profile", new JSONObject().put("name", name));
                if (!profile.getJSONObject("contact").getString("id").equals(data.getJSONObject("profile").getString("id"))) throw new Exception("Profile mismatch");
                data.put("profile", profile.getJSONObject("contact")).put("invite", profile.getString("invite")).put("profile_named", true);
                // the design notes: first chat setup turns online delivery on, only if the user
                // never chose and Parano1d mode is off (no servers there).
                if (!data.has("online_delivery") && !data.optBoolean("paranoid_mode")) { data.put("online_delivery", true); setOnlineDelivery(true); }
                store.save(data); return view();
            }
            case "allow_screenshots": {
                getSharedPreferences("interface", MODE_PRIVATE).edit().putBoolean("allow_screenshots", request.getBoolean("enabled")).apply();
                runOnUiThread(this::applyCapturePolicy); return view();
            }
            case "scan_qr": {
                String kind = request.getString("kind"), scanId = request.getString("scan_id");
                if (kind.equals("gift")) requireGiftCards();
                if (!(kind.equals("address") || kind.equals("contact") || kind.equals("mining") || kind.equals("gift") || kind.equals("vpn") || kind.equals("walletlink") && WALLET_LINK) || !scanId.matches("[0-9]{1,12}")) throw new Exception("Choose an address or contact to scan.");
                if (pendingScanId != null) throw new Exception("Finish the current scan first.");
                pendingScanKind = kind; pendingScanId = scanId;
                runOnUiThread(() -> {
                    try {
                        if (appLock.needsUnlock() || !visible) throw new Exception("Unlock Parano1d before scanning.");
                        com.journeyapps.barcodescanner.ScanOptions options = new com.journeyapps.barcodescanner.ScanOptions()
                            .setDesiredBarcodeFormats(com.journeyapps.barcodescanner.ScanOptions.QR_CODE)
                            .setCaptureActivity(QrScanActivity.class).setBeepEnabled(false).setBarcodeImageEnabled(false).setOrientationLocked(false)
                            .setPrompt(kind.equals("mining") ? "Point your camera at the pairing QR on your mining computer's dashboard." : kind.equals("contact") ? "Point your camera at a Parano1d contact QR code." : "Point your camera at a NOID receiving QR code.");
                        Intent scan = options.createScanIntent(this).putExtra("paramo1d.scan.kind", kind);
                        startActivityForResult(scan, QR_SCAN_REQUEST);
                    } catch (Exception unavailable) {
                        pendingScanId = null; pendingScanKind = null;
                        try { deliverScan(new JSONObject().put("scan_id", scanId).put("error", "The camera could not be opened. You can paste the text instead.")); } catch (Exception ignored) {}
                    }
                });
                return new JSONObject().put("opening", true);
            }
            case "lock_now": appLock.lock(); pauseNode(); runOnUiThread(this::showLockScreen); forgetSealedWallet(); return new JSONObject().put("locked", true);
            // iOS 68 key passphrase on every wallet (optional; required on a cold signer): a second seal on the wallet record.
            case "key_passphrase_set": {
                requireIdentity();
                if (store.sealed()) throw new Exception("A key passphrase is already set.");
                String phrase = request.optString("passphrase");
                if (phrase.codePointCount(0, phrase.length()) < SecureStore.SEAL_MIN_LENGTH || phrase.length() > 1024) throw new Exception("At least 8 characters. A few random words is strongest.");
                if (!phrase.equals(request.optString("confirm"))) throw new Exception("The two passphrases don't match.");
                confirmUser("Set a key passphrase");
                store.enableSeal(phrase, data); return view();
            }
            case "key_passphrase_change": {
                requireIdentity();
                if (!store.sealed()) throw new Exception("No key passphrase is set.");
                String phrase = request.optString("passphrase");
                if (phrase.codePointCount(0, phrase.length()) < SecureStore.SEAL_MIN_LENGTH || phrase.length() > 1024) throw new Exception("At least 8 characters. A few random words is strongest.");
                if (!phrase.equals(request.optString("confirm"))) throw new Exception("The two passphrases don't match.");
                store.changeSeal(request.optString("old_passphrase"), phrase, data); return view();
            }
            case "key_passphrase_remove": {
                requireIdentity();
                if (coldSignerMode()) throw new Exception("A cold phone keeps its key passphrase. Stop cold mode first.");
                store.removeSeal(request.optString("passphrase"), data);
                if (data.optJSONObject("prefs") != null) data.getJSONObject("prefs").remove("passphrase_every_approval"); // iOS 69: off with the passphrase
                store.save(data); return view();
            }
            case "phone_security": runOnUiThread(() -> startActivity(new Intent(android.provider.Settings.ACTION_SECURITY_SETTINGS))); return new JSONObject().put("opening", true);
            case "notification_settings": runOnUiThread(() -> startActivity(new Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(android.provider.Settings.EXTRA_APP_PACKAGE,getPackageName()))); return new JSONObject().put("opening", true);
            case "chat_storage": return ChatHistory.summary(data, store.savedBytes(), SecureStore.ADMISSION_BYTES);
            // Audit 177b: Message requests. Names are as the sender claims; accepting is only by adding their own invitation.
            case "requests_open": {
                String sender = request.getString("sender"); if (!sender.matches("[0-9a-f]{64}")) throw new Exception("Choose a request.");
                return new JSONObject().put("sender", sender).put("messages", ChatInbox.requestMessages(requests(), sender)).put("kind", requestKind(sender));
            }
            // iOS 58/60: private chat requests (send from #parano1d, accept, cancel).
            case "chat_request_send": {
                JSONObject card = ChatRequests.card(request.optJSONObject("card"));
                if (card == null) throw new Exception("This member can't receive requests.");
                sealRequest("request", card, request.optString("note")); store.save(data); flushOutbox(); return view();
            }
            case "chat_request_accept": {
                String sender = request.getString("sender"); if (!sender.matches("[0-9a-f]{64}")) throw new Exception("Choose a request.");
                JSONObject newest = null; JSONArray list = requests().optJSONArray("messages");
                for (int i = 0; list != null && i < list.length(); i++) {
                    JSONObject m = list.getJSONObject(i); JSONObject from = m.optJSONObject("sender");
                    if (from == null || !sender.equals(from.optString("id"))) continue;
                    JSONObject message = m.optJSONObject("message"); JSONObject parsed = message == null || !"text".equals(message.optString("type")) ? null : ChatRequests.parse(message.optString("text"));
                    if (parsed != null && (newest == null || m.optLong("created_ms") >= newest.optLong("created_ms"))) newest = new JSONObject(m.toString()).put("parsed", parsed);
                }
                if (newest == null || !newest.getJSONObject("parsed").optString("kind").equals("request")) throw new Exception("This isn't a private chat request, or it was withdrawn.");
                JSONObject signer = ChatRequests.card(newest.getJSONObject("sender"));
                JSONObject contact = core("contact_import", new JSONObject().put("uri", newest.getJSONObject("parsed").getString("invitation"))).getJSONObject("contact");
                if (!ChatRequests.matches(contact, signer)) throw new Exception("This request's invitation doesn't match its sender, so it wasn't saved.");
                confirmUser("Approve this private chat request");
                rememberInvitation(contact, newest.getJSONObject("parsed").getString("invitation"));
                addContact(contact); ChatInbox.accept(data, sender); ChatRequests.remove(data, sender);
                String warning = null;
                try { sealRequest("accepted", signer, ""); } catch (Exception notSent) { warning = "Saved. They'll be told once you're back online with Online message delivery on."; }
                store.save(data); if (warning == null) flushOutbox();
                JSONObject result = view(); if (warning != null) result.put("notice", warning); return result;
            }
            case "chat_request_cancel": {
                String peer = request.getString("id"); if (!peer.matches("[0-9a-f]{64}")) throw new Exception("Choose a request.");
                JSONObject card = ChatRequests.pendingCard(data, peer, System.currentTimeMillis());
                if (card == null) return view();
                ChatRequests.remove(data, peer); store.save(data); // forgotten here first: a later acceptance never adds them
                String warning = null;
                try { sealRequest("withdrawn", card, ""); store.save(data); flushOutbox(); }
                catch (Exception notSent) { warning = "Cancelled on this phone. They may still see your request until you're back online."; }
                JSONObject result = view(); if (warning != null) result.put("notice", warning); return result;
            }
            case "chat_requests_allow": { data.put("allow_chat_requests", request.getBoolean("enabled")); store.save(data); return view(); }
            case "requests_delete": { String sender = request.getString("sender"); if (!sender.matches("[0-9a-f]{64}")) throw new Exception("Choose a request."); discardRequests(sender); return view(); }
            case "requests_block": {
                String sender = request.getString("sender"); if (!sender.matches("[0-9a-f]{64}")) throw new Exception("Choose a request.");
                JSONObject safety = chatSafety(); JSONArray blocked = safety.getJSONArray("blocked"); boolean listed = false;
                for (int i = 0; i < blocked.length(); i++) listed |= blocked.getString(i).equals(sender);
                if (!listed) blocked.put(sender);
                data.put("chat_safety", safety); discardRequests(sender); return view();
            }
            // R1: "Show older messages (n)" and deleting an older message.
            case "chat_older": {
                String scope = request.getString("chat"); if (!scope.equals("g:parano1d") && !scope.matches("d:[0-9a-f]{64}")) throw new Exception("Choose a conversation.");
                java.io.File file = new java.io.File(getFilesDir(), "older.pmc");
                return new JSONObject().put("chat", scope).put("messages", file.exists() ? ChatInbox.olderFor(readSide(older()), data, scope) : new JSONArray());
            }
            case "chat_older_delete": {
                String messageId = request.getString("id"); if (!messageId.matches("[0-9a-f]{64}")) throw new Exception("Choose a message.");
                removeOlder(new HashSet<>(java.util.Collections.singleton(messageId)), null); store.save(data); return view();
            }
            case "delete_conversation": {
                if (!request.optBoolean("confirmed")) throw new Exception("Confirm deleting this chat and contact.");
                String scope = request.getString("chat");
                JSONObject next = ChatHistory.deleteConversation(data, scope, System.currentTimeMillis());
                ChatHistory.apply(data, next); removeOlder(new HashSet<>(), scope); store.save(data);
                android.app.NotificationManager manager = getSystemService(android.app.NotificationManager.class);
                manager.cancel(1000 + Math.floorMod(scope.hashCode(),1000000));
                if (data.getJSONArray("messages").length() < ChatHistory.MAX_MESSAGES && !store.isFull()) manager.cancel("storage", 1);
                if (scope.equals(activeConversation)) activeConversation = "";
                nextInboxAttempt = 0; poll(); return view();
            }
            case "clear_history": {
                if (!request.optBoolean("confirmed")) throw new Exception("Confirm clearing local chat history.");
                JSONObject next = ChatHistory.clear(data, request.optJSONArray("chats"), System.currentTimeMillis());
                ChatHistory.apply(data, next);
                JSONArray cleared = request.getJSONArray("chats"); for (int i = 0; i < cleared.length(); i++) removeOlder(new HashSet<>(), cleared.getString(i));
                store.save(data);
                android.app.NotificationManager manager = getSystemService(android.app.NotificationManager.class);
                JSONArray selected = request.getJSONArray("chats");
                for (int i = 0; i < selected.length(); i++) manager.cancel(1000 + Math.floorMod(selected.getString(i).hashCode(),1000000));
                if (data.getJSONArray("messages").length() < ChatHistory.MAX_MESSAGES && !store.isFull()) manager.cancel("storage", 1);
                nextInboxAttempt = 0; poll(); return view();
            }
            case "view_chat": {
                String scope = request.getString("chat");
                if (!scope.isEmpty() && !scope.equals("g:parano1d") && !scope.matches("d:[0-9a-f]{64}")) throw new Exception("Choose a conversation.");
                activeConversation = scope;
                boolean flow=request.optBoolean("payment_flow"); if (flow && !paymentFlow) paymentFlowSince=System.currentTimeMillis(); paymentFlow=flow;
                walletVisible=request.optBoolean("wallet_visible");
                return new JSONObject().put("updated",true);
            }
            case "mark_read": {
                String scope = request.getString("chat"), marker = request.getString("message_id"); JSONArray messages = data.getJSONArray("messages"); boolean found = false;
                if (!visible) return view();
                if (!scope.equals("g:parano1d") && !scope.matches("d:[0-9a-f]{64}")) throw new Exception("Choose a conversation.");
                for (int i = 0; i < messages.length(); i++) if (messages.getJSONObject(i).getString("id").equals(marker) && messages.getJSONObject(i).getString("chat").equals(scope)) { found = true; break; }
                if (found && !data.getJSONObject("read_messages").optString(scope).equals(marker)) { data.getJSONObject("read_messages").put(scope,marker); store.save(data); }
                if (found) getSystemService(android.app.NotificationManager.class).cancel(1000 + Math.floorMod(scope.hashCode(),1000000));
                return view();
            }
            case "paranoid_mode": {
                if (!watchMode()) requireIdentity();
                boolean enabled=request.getBoolean("enabled");
                if(enabled==data.optBoolean("paranoid_mode")) return view();
                if(paymentFlow || !sendingPayments.isEmpty() || data.getJSONObject("chain").optBoolean("running") && !data.getJSONObject("chain").optBoolean("automatic")) throw new Exception("Finish the current payment first. Parano1d mode can be changed once it has been prepared or sent.");
                nativeResult(new JSONObject().put("op","wallet_mode").put("enabled",enabled));
                data.put("paranoid_mode",enabled);ParanoidNetwork.on=enabled;data.remove("pending_review");publicChatEnabled=publicRoomOn();WatchBridge.publish(this);saveBackgroundWatch();
                getSharedPreferences("interface", MODE_PRIVATE).edit().putBoolean("orange", enabled).apply(); HomeWidgets.refreshAll(this);
                if (enabled) VoiceControls.save(this, VoiceControls.apply(VoiceControls.current(this), new JSONObject().put(VoiceControls.CHAT_READ, false).put(VoiceControls.CHAT_SEND, false)));
                { final String look = getSharedPreferences("interface", MODE_PRIVATE).getString("theme", "system"); if (look.equals("terminal")) runOnUiThread(() -> applySystemTheme(look)); }
                connectionGeneration++;nextInboxAttempt=0;
                directClient.dispatcher().cancelAll();
                data.getJSONObject("chain").put("mode_pending",enabled);
                nodeControl(false);nextNodeAttempt=0;store.save(data);
                paranoidModeHaptic();
                return view();
            }
            case "vpn_help_seen": {
                if (!watchMode()) requireIdentity();
                if(request.optString("id").matches("(chat|wallet):[0-9]{1,16}")) {
                    long until=System.currentTimeMillis()+ConnectionAdvisor.COOLDOWN_MS;
                    connectionAdvisor.suppressUntil(until);
                    application.getSharedPreferences("interface",MODE_PRIVATE).edit().putLong("vpn_hint_until",until).apply();
                }
                return view();
            }
            case "settings": {
                JSONArray relays = request.getJSONArray("relays"); if (relays.length() > 3) throw new Exception("Use up to three delivery relays");
                JSONArray checked = new JSONArray(); for (int i = 0; i < relays.length(); i++) checked.put(checkEndpoint(relays.getString(i)));
                String rpc = request.optString("rpc").trim(); if (!rpc.isEmpty()) checkEndpoint(rpc);
                JSONArray backups = request.optJSONArray("rpc_backups"), checkedBackups = new JSONArray();
                if (backups != null) { if (backups.length() > 3) throw new Exception("Use up to three backup chain endpoints"); for (int i = 0; i < backups.length(); i++) checkedBackups.put(checkEndpoint(backups.getString(i))); }
                data.put("settings", new JSONObject().put("relays", checked).put("rpc", rpc).put("rpc_backups", checkedBackups).put("theme", data.getJSONObject("settings").optString("theme", "system"))); connectionGeneration++; data.put("connection", new JSONObject().put("online", false)); nextInboxAttempt = 0; directClient.dispatcher().cancelAll(); store.save(data); poll(); return view();
            }
            case "join_group": if (!request.getString("room").equals("parano1d")) throw new Exception("This version uses the community chat"); return view();
            case "import_contact": {
                JSONObject contact = core("contact_import", new JSONObject().put("uri", request.getString("uri"))).getJSONObject("contact");
                boolean known = false; JSONArray saved = data.getJSONArray("contacts");
                for (int i = 0; i < saved.length(); i++) known |= saved.getJSONObject(i).getString("id").equals(contact.getString("id"));
                rememberInvitation(contact, request.getString("uri"));
                JSONObject result = addContact(contact);
                // iOS 58: after adding someone from their invitation, send them a request so they can add you back with
                // one tap. Skipped when they already messaged you; silent when delivery is off. Adding never depends on it.
                if (!known && !ChatInbox.hasReceivedFrom(data, contact.getString("id"))) {
                    JSONObject card = ChatRequests.card(contact);
                    if (card != null) try { sealRequest("request", card, ""); store.save(data); flushOutbox(); result = view(); } catch (Exception skipped) { }
                }
                return result;
            }
            case "add_contact": return addContact(request.getJSONObject("contact"));
            case "send": sendMessage(request.getString("chat"), request.getJSONObject("message")); data.getJSONObject("drafts").remove(request.getString("chat")); flushOutbox(); store.save(data); return view();
            case "save_draft": {
                String scope = request.getString("chat"), text = request.optString("text"), reply = request.optString("reply_to");
                if (!scope.equals("g:parano1d") && !scope.matches("d:[0-9a-f]{64}")) throw new Exception("Choose a conversation.");
                if (scope.startsWith("d:")) findContact(scope.substring(2));
                if (text.getBytes(StandardCharsets.UTF_8).length > 4096 || !reply.isEmpty() && !reply.matches("[0-9a-f]{64}")) throw new Exception("Draft exceeds the message limit.");
                JSONObject drafts = data.getJSONObject("drafts");
                JSONObject next = new JSONObject().put("text", text).put("reply_to", reply);
                if (!drafts.has(scope) && text.isEmpty() && reply.isEmpty() || drafts.has(scope) && drafts.getJSONObject(scope).toString().equals(next.toString())) return new JSONObject().put("saved", true);
                if (text.isEmpty() && reply.isEmpty()) drafts.remove(scope);
                else {
                    if (!drafts.has(scope) && drafts.length() >= 1001) throw new Exception("Too many saved drafts.");
                    drafts.put(scope, next);
                }
                store.save(data); return new JSONObject().put("saved", true);
            }
            case "preview_contact": return core("contact_import", new JSONObject().put("uri", request.getString("uri")));
            case "open_link": {
                String target = request.getString("url");
                java.net.URI link = new java.net.URI(target);
                if (target.length() > 8192 || !("https".equalsIgnoreCase(link.getScheme()) || "http".equalsIgnoreCase(link.getScheme())) || link.getHost() == null || link.getUserInfo() != null) throw new Exception("Choose a valid web link.");
                runOnUiThread(() -> { try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(target)).addCategory(Intent.CATEGORY_BROWSABLE)); } catch (android.content.ActivityNotFoundException unavailable) { android.widget.Toast.makeText(this, I18n.t("Install a browser to open web links."), android.widget.Toast.LENGTH_SHORT).show(); } });
                return new JSONObject().put("opening", true);
            }
            case "explorer_tx": {
                // Always the Parano1d World explorer (owner, 29 Nov; iOS 218): when our node is down, that page itself shows
                // what it can get from other explorers, so the link never needs to leave our site. No status request first.
                String txid = request.getString("txid").toLowerCase(java.util.Locale.ROOT);
                if (!txid.matches("[0-9a-f]{64}")) throw new Exception("Not a valid transaction ID.");
                final String target = "https://parano1dworld.com/#Explorer/tx/" + txid;
                runOnUiThread(() -> { try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(target)).addCategory(Intent.CATEGORY_BROWSABLE)); } catch (android.content.ActivityNotFoundException none) { android.widget.Toast.makeText(this, I18n.t("Install a browser to open web links."), android.widget.Toast.LENGTH_SHORT).show(); } });
                return new JSONObject().put("opening", true);
            }
            case "invoice": {
                core("amount", new JSONObject().put("amount", request.getString("amount")));
                String address = data.getJSONObject("profile").getString("address");
                JSONObject invoice = new JSONObject().put("type", "invoice").put("invoice_id", randomHex(16)).put("address", address).put("amount", request.getString("amount")).put("memo", request.optString("memo"));
                sendMessage("d:" + request.getString("contact_id"), invoice); flushOutbox(); store.save(data); return view();
            }
            case "poll": if (!watchMode()) poll(); return view();
            case "public_chat": { requireIdentity(); boolean on = request.getBoolean("enabled"); data.put("public_chat", on); publicChatEnabled = publicRoomOn(); connectionGeneration++; nextInboxAttempt = 0; store.save(data); WatchBridge.publish(this); poll(); return view(); }
            case "watch_settings": return WatchPolicy.settings(this);
            case "moderation_refresh": {
                // Called by the UI only while #parano1d is open; the app is unlocked when ops run. Offline mode makes no request.
                if (data.optJSONObject("connection") == null || !data.getJSONObject("connection").optBoolean("online") || !publicChatEnabled) return view();
                final boolean tunnel = routeOn();
                final JSONObject copy = new JSONObject(data.toString());
                new Thread(() -> {
                    try {
                        if (ModerationFeed.refresh(application, copy, tunnel)) {
                            final JSONObject accepted = copy.getJSONObject("moderation");
                            chatWorker.execute(() -> { try { data.put("moderation", accepted); store.save(data); publishView(); } catch (Exception ignored) { } });
                        }
                    } catch (Exception rejected) { android.util.Log.i("Paramo1dWallet", "Moderation list not applied: " + rejected.getMessage()); }
                }, "parano1d-moderation").start();
                return view();
            }
            case "chat_safety_set": {
                // Chat rules agreement, on-device blocking and chat order (like iOS ChatSafety); stored only on this phone.
                JSONObject safety = chatSafety();
                if (request.has("rules_accepted")) safety.put("rules_accepted", request.getBoolean("rules_accepted"));
                if (request.has("blocked")) {
                    JSONArray in = request.getJSONArray("blocked"), out = new JSONArray(); Set<String> seen = new HashSet<>();
                    // iOS 61 (owner: "it should not give option to hide and block yourself"): your own chat identity is never blocked.
                    String self = data.optJSONObject("profile") == null ? "" : data.getJSONObject("profile").optString("id");
                    for (int i = 0; i < in.length() && out.length() < 2048; i++) { String id = in.getString(i); if (id.matches("[0-9a-f]{16,128}") && !id.equals(self) && seen.add(id)) out.put(id); }
                    safety.put("blocked", out);
                    for (int i = 0; i < out.length(); i++) if (ChatInbox.requestMessages(requests(), out.getString(i)).length() > 0) discardRequests(out.getString(i));
                }
                if (request.has("order")) {
                    JSONArray in = request.getJSONArray("order"), out = new JSONArray(); Set<String> seen = new HashSet<>();
                    for (int i = 0; i < in.length() && out.length() < 4096; i++) { String key = in.getString(i); if (key.matches("[dg]:[0-9A-Za-z_-]{1,128}") && seen.add(key)) out.put(key); }
                    safety.put("order", out);
                }
                data.put("chat_safety", safety); store.save(data); return view();
            }
            case "prefs_set": {
                JSONObject prefs = data.optJSONObject("prefs") == null ? new JSONObject().put("live_prices", true) : data.getJSONObject("prefs");
                if (request.has("live_prices")) prefs.put("live_prices", request.getBoolean("live_prices"));
                if (request.has("external_media")) prefs.put("external_media", request.getBoolean("external_media"));
                if (request.has("wallet_via_nodes")) prefs.put("wallet_via_nodes", request.getBoolean("wallet_via_nodes"));
                if (request.has("server_lookups")) prefs.put("server_lookups", request.getBoolean("server_lookups"));
                if (request.has("passphrase_every_approval")) {
                    boolean on = request.getBoolean("passphrase_every_approval");
                    if (on && (store == null || !store.sealed())) throw new Exception("Set a key passphrase first.");
                    if (!on) confirmUser("Stop asking for the key passphrase before every approval");
                    prefs.put("passphrase_every_approval", on);
                }
                if (request.has("privacy_level")) {
                    // "Reset to defaults" and choosing a level change only these four switches: never keys, wallets, contacts or payments.
                    String level = request.getString("privacy_level");
                    if (!level.equals("private") && !level.equals("fast")) throw new Exception("Choose Private or Fast.");
                    if (data.optBoolean("paranoid_mode")) throw new Exception("Turn off Parano1d mode first.");
                    JSONObject preset = privacyPreset(level); prefs.put("privacy_level", level);
                    for (String key : PRIVACY_SWITCHES) prefs.put(key, preset.getBoolean(key));
                }
                if (request.has("large_payments")) prefs.put("large_payments", request.getBoolean("large_payments"));
                if (request.has("large_payments_threshold")) { String t = request.getString("large_payments_threshold").trim(); if (t.length() > 24) throw new Exception("Enter an amount above zero."); prefs.put("large_payments_threshold", t); }
                if (request.has("background_node")) { prefs.put("background_node", request.getBoolean("background_node")); NodeSyncJob.schedule(application, request.getBoolean("background_node") && data.has("seed_hex")); }
                data.put("prefs", prefs); store.save(data); savePrivacyFlags(); return view();
            }
            case "speed_health": return SpeedHealth.view(this);
            case "block_times": {
                // iOS 237 #20: the time of each block from this phone's own verified headers (local read, nothing sent).
                JSONArray heights = new JSONArray(); JSONArray asked = request.optJSONArray("heights");
                for (int i = 0; asked != null && i < asked.length() && heights.length() < 200; i++) if (asked.optLong(i) > 0) heights.put(asked.optLong(i));
                try { return AssetSend.node(new JSONObject().put("op", "block_times").put("heights", heights).put("data_dir", new File(getFilesDir(), "chain").getAbsolutePath())); }
                catch (Exception notYet) { return new JSONObject().put("times", new JSONObject()); }
            }
            case "crash_reports": return CrashReports.list(this);
            case "crash_delete": return CrashReports.delete(this, request.getString("id"));
            case "crash_email": {
                Intent mail = CrashReports.email(this, request.getString("id"));
                if (mail.resolveActivity(getPackageManager()) == null) throw new Exception("No email app is set up. Copy the report and send it to support@koajent.com.");
                runOnUiThread(() -> { try { startActivity(mail); } catch (android.content.ActivityNotFoundException unavailable) { } });
                return new JSONObject().put("opening", true);
            }
            case "report_email": {
                // The person reviews and sends the report in their own email app; nothing else is attached.
                String subject = request.getString("subject"), body = request.getString("body");
                if (subject.length() > 300 || body.length() > 20000) throw new Exception("Report is too long.");
                Intent mail = new Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:")).putExtra(Intent.EXTRA_EMAIL, new String[]{"support@koajent.com"})
                    .putExtra(Intent.EXTRA_SUBJECT, subject).putExtra(Intent.EXTRA_TEXT, body);
                if (mail.resolveActivity(getPackageManager()) == null) throw new Exception("No email app is set up. Copy the report and send it to support@koajent.com.");
                runOnUiThread(() -> { try { startActivity(mail); } catch (android.content.ActivityNotFoundException unavailable) { } });
                return new JSONObject().put("opening", true);
            }
            case "watch_settings_set": WatchPolicy.update(this, request); WatchBridge.publish(this); HomeWidgets.refreshBalance(this); return WatchPolicy.settings(this);
            case "wallet_pin_set": WalletPin.set(this, request.optString("current"), request.getString("pin")); WatchPolicy.endSessions(); return WatchPolicy.settings(this);
            case "theme": {
                String theme = request.getString("value");
                if (!theme.equals("light") && !theme.equals("dark") && !theme.equals("system") && !theme.equals("world") && !theme.equals("cyber") && !theme.equals("terminal")) throw new Exception("Choose a display theme");
                data.getJSONObject("settings").put("theme", theme); getSharedPreferences("interface", MODE_PRIVATE).edit().putString("theme", theme).apply(); HomeWidgets.refreshAll(this); store.save(data); runOnUiThread(() -> applySystemTheme(theme)); WatchBridge.publish(this); return view();
            }
            case "background_enable":
                askNotificationPermission();
                application.startForegroundService(new Intent(application, DeliveryService.class)); data.put("background_delivery", true); store.save(data); return view();
            case "background_disable":
                stopDelivery(); application.stopService(new Intent(application, DeliveryService.class)); return view();
            // Bring-your-own VPN (owner, 6 Dec): import, remove, and what happens when it's down.
            case "vpn_import": {
                JSONObject config = WgConfig.parse(request.getString("text")); // refuses anything malformed
                saveUserVpn(config); request.remove("text");
                restartUserVpn();
                return view();
            }
            // iOS 66: while a cold wallet code shows, full brightness and no screen timeout; both restored after.
            case "screen_bright": {
                final boolean on = request.getBoolean("on");
                runOnUiThread(() -> {
                    android.view.WindowManager.LayoutParams attrs = getWindow().getAttributes();
                    attrs.screenBrightness = on ? 1f : android.view.WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE; getWindow().setAttributes(attrs);
                    if (on) getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); else getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                });
                return new JSONObject().put("on", on);
            }
            // iOS 67: the duplicate-send list (recipient and amount) lives only in the Keystore-encrypted store, never in
            // the web view's storage; entries older than 10 minutes are dropped whenever it is read or written.
            case "recent_send_record": {
                String to = request.getString("to"), amount = request.getString("amount");
                if (!to.matches("[0-9a-z]{8,128}") || !amount.matches("[0-9]{1,20}")) throw new Exception("Invalid send record.");
                JSONArray list = freshRecentSends(); JSONArray next = new JSONArray().put(new JSONObject().put("to", to).put("amount", amount).put("at", System.currentTimeMillis()));
                for (int i = 0; i < list.length() && next.length() < 20; i++) next.put(list.get(i));
                data.put("recent_sends", next); store.save(data); return view();
            }
            case "vpn_import_file": {
                runOnUiThread(() -> { backupPickerActive = true; startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), 42); });
                return new JSONObject().put("selecting", true);
            }
            case "vpn_remove": {
                if (data.optBoolean("protected_route")) {
                    pendingProtection = false; data.put("protected_route", false); protectedRoute = false; vpnDirect = false;
                    core("route_set", new JSONObject()); tunnelCore(new JSONObject().put("op", "stop")); tunnelState = new JSONObject().put("enabled", false);
                    connectionGeneration++; data.put("connection", new JSONObject().put("online", false)); nextInboxAttempt = 0;
                }
                saveUserVpn(null); store.save(data); poll(); return view();
            }
            case "vpn_block_when_down": {
                data.put("vpn_block_when_down", request.getBoolean("enabled")); store.save(data);
                if (data.optBoolean("protected_route") && !tunnelState.optBoolean("connected") && !systemVpnActive()) { // apply at once
                    if (request.getBoolean("enabled")) { vpnDirect = false; core("route_set", new JSONObject().put("port", 65534).put("token", randomHex(32))); tunnelState.put("blocked", true).remove("direct"); }
                    else { vpnDirect = true; core("route_set", new JSONObject()); tunnelState.put("direct", true).remove("blocked"); }
                    connectionGeneration++;
                }
                return view();
            }
            case "protection_enable":
                if (userVpn() == null) throw new Exception("Import your VPN configuration first.");
                if(data.getJSONObject("chain").optBoolean("running") && !data.getJSONObject("chain").optBoolean("automatic") && !activeChainOperation.equals("sync")) throw new Exception("Wait for the current wallet operation");
                restartingWalletRoute=data.getJSONObject("chain").optBoolean("running");
                nodeControl(false);
                askNotificationPermission();
                application.startForegroundService(new Intent(application, DeliveryService.class));
                data.put("background_delivery", true);
                if(data.getJSONObject("chain").optBoolean("running")) {
                    pendingProtection=true; data.put("protected_route",true);
                    tunnelState=new JSONObject().put("enabled",true).put("checking",true);store.save(data);
                } else beginProtection();
                runOnUiThread(() -> web.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK));
                return view();
            case "protection_disable":
                if (data.getJSONObject("chain").optBoolean("running") && !data.getJSONObject("chain").optBoolean("automatic") && !activeChainOperation.equals("sync")) throw new Exception("Wait for the current wallet operation");
                restartingWalletRoute=data.getJSONObject("chain").optBoolean("running");
                nodeControl(false);
                pendingProtection=false; vpnDirect=false;
                data.put("protected_route", false); store.save(data); protectedRoute = false;
                connectionGeneration++; data.put("connection", new JSONObject().put("online", false)); nextInboxAttempt = 0;
                core("route_set", new JSONObject()); tunnelCore(new JSONObject().put("op", "stop"));
                tunnelState = new JSONObject().put("enabled", false); poll(); return view();
            case "tap_receive_start": {
                // Owner, 5 Dec: tap to pay over Bluetooth only (no NFC entitlement or fees). The request carries this wallet's
                // public address, the amount and the chat name; nothing secret.
                // iOS 75: the amount may be left empty: it's sent as "0" ("any amount") and the payer chooses it. The optional
                // note (up to 40) is shown to the payer in the request's name field.
                requireTapPermission();
                String amount = request.optString("amount", "0").trim(); if (amount.isEmpty()) amount = "0";
                if (!amount.matches("[0-9]{1,12}(\\.[0-9]{1,6})?")) throw new Exception("Enter an amount above zero, or leave it empty for any amount.");
                WalletKeys.micronoid(amount);
                if (new java.math.BigDecimal(amount).signum() == 0) amount = "0";
                String note = request.optString("note", "").trim().replaceAll("[\\p{Cntrl}]", " ");
                if (note.length() > 40) note = note.substring(0, 40);
                JSONObject tapRequest = new JSONObject().put("v", 1).put("type", "tap_request").put("request_id", randomHex(16)).put("address", ownerAddress())
                    .put("amount", amount).put("name", note).put("created_ms", System.currentTimeMillis());
                tapPay().receive(tapRequest); tapState = new JSONObject().put("mode", "receive").put("status", "Starting Bluetooth…").put("request", tapRequest);
                return view();
            }
            case "tap_pay_start": requireTapPermission(); tapPay().find(); tapState = new JSONObject().put("mode", "pay").put("status", "Starting Bluetooth…"); return view();
            case "tap_pay_deliver": {
                String txid = request.getString("txid"); JSONArray packets = data.getJSONArray("prepared_payments"); JSONObject packet = null;
                for (int i = 0; i < packets.length(); i++) if (packets.getJSONObject(i).optString("txid").equals(txid)) packet = packets.getJSONObject(i);
                if (packet == null || !packet.has("intent_hex")) throw new Exception("That payment isn't saved on this phone.");
                tapPay().deliver(packet.getString("intent_hex")); packet.put("tap_delivered", true); store.save(data);
                return view();
            }
            case "tap_stop": if (tapPay != null) tapPay.stop(); tapState = new JSONObject(); tapApproval = null; return view();
            case "tap_approve": {
                // iOS 75 "Approve and tap": a fresh approval now, held for 60 seconds for this amount and the next tap only.
                if (watchMode()) throw new Exception("This is a watch-only address, so it can't send.");
                String amount = request.getString("amount").trim();
                String micro = WalletKeys.micronoid(amount);
                TapApproval.make(micro, System.currentTimeMillis()); // refuses 0 or a malformed amount before asking
                confirmUser("Approve paying " + new java.math.BigDecimal(amount).stripTrailingZeros().toPlainString() + " NOID by tap");
                tapApproval = TapApproval.make(micro, System.currentTimeMillis());
                return view();
            }
            case "tap_approval_cancel": tapApproval = null; return view();
            case "mesh_request_start": {
                // "Refresh through a nearby phone": public chain facts and this wallet's public address only.
                if (data.optBoolean("paranoid_mode")) throw new Exception("Refresh through a nearby phone is off in Parano1d mode: the nearby phone would look up this wallet's coins through a server.");
                if (coldSignerMode()) throw new Exception("This phone is a cold signer. Bluetooth stays off.");
                if (watchMode()) throw new Exception("This is a watch-only address. It refreshes when this phone is online.");
                requireIdentity(); requireTapPermission();
                JSONObject info = AssetSend.node(new JSONObject().put("op", "mesh_request_info").put("data_dir", new File(getFilesDir(), "chain").getAbsolutePath()));
                String hash = info.optString("have_hash"), origin = info.optString("origin_key", "");
                long have = info.optLong("have_height");
                if (have <= 0 || !hash.matches("[0-9a-f]{64}")) throw new Exception("This phone has no verified chain yet. Go online once first.");
                byte[] bytes = MeshRefresh.encodeRequest(MeshRefresh.newRequestId(), ownerAddress(), have, hash, origin, System.currentTimeMillis());
                if (bytes == null) throw new Exception("The refresh request couldn't be made.");
                meshOwner = this; meshRefresh().request(bytes);
                JSONObject starting = new JSONObject(meshState.toString()).put("requesting", true).put("state", "Starting Bluetooth…").put("failure", "").put("progress", 0);
                starting.remove("refreshed_height"); meshState = starting;
                return view();
            }
            case "mesh_request_stop": if (meshRefresh != null) meshRefresh.stopRequest(); return view();
            case "mesh_help": {
                boolean on = request.getBoolean("enabled");
                if (on) { if (coldSignerMode()) throw new Exception("This phone is a cold signer. Bluetooth stays off."); requireTapPermission(); }
                data.put("mesh_help", on); store.save(data);
                if (!on && meshRefresh != null) meshRefresh.help(false);
                return view();
            }
            case "nearby_start": if (coldSignerMode()) throw new Exception("This phone is a cold signer. Bluetooth stays off."); runOnUiThread(this::startNearby); return view();
            case "nearby_stop": runOnUiThread(() -> stopService(new Intent(this, NearbyService.class))); return view();
            case "nearby_scan": NearbyService.scan(); return view();
            case "nearby_connect": NearbyService.connect(request.getString("address")); return view();
            case "nearby_visible": runOnUiThread(() -> startActivityForResult(new Intent(android.bluetooth.BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE).putExtra(android.bluetooth.BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION, 120), 63)); return view();
            case "share_prepared": {
                JSONArray packets = data.getJSONArray("prepared_payments");
                for (int i = 0; i < packets.length(); i++) if (packets.getJSONObject(i).getString("txid").equals(request.getString("txid"))) {
                    String destination = request.optString("chat", "g:parano1d");
                    if (!destination.equals("g:parano1d") && !destination.startsWith("d:")) throw new Exception("Choose the community or a contact");
                    sendMessage(destination, new JSONObject().put("type", "transaction").put("intent_hex", packets.getJSONObject(i).getString("intent_hex"))); watch(request.getString("txid"), destination); flushOutbox(); store.save(data); return view();
                }
                throw new Exception("Authorized payment is unavailable");
            }
            case "retry_payment": {
                JSONArray packets = data.getJSONArray("prepared_payments");
                for (int i = 0; i < packets.length(); i++) if (packets.getJSONObject(i).getString("txid").equals(request.getString("txid"))) { queueOwnBroadcast(packets.getJSONObject(i)); return view(); }
                throw new Exception("Saved payment is unavailable.");
            }
            case "share_receipt": {
                String txid = request.getString("txid"), encoded = ""; boolean verified = false;
                JSONArray receipts = data.getJSONArray("receipts");
                for (int i = 0; i < receipts.length(); i++) { JSONObject receipt = receipts.getJSONObject(i); if (receipt.optBoolean("verified") && receipt.optString("txid").equals(txid)) { verified = true; encoded = receipt.optString("receipt_hex"); break; } }
                if (!verified) throw new Exception("Check this payment before sharing its receipt.");
                if (encoded.isEmpty()) { JSONArray observations = data.getJSONArray("observations"); for (int i = 0; i < observations.length(); i++) { JSONObject message = observations.getJSONObject(i).getJSONObject("message"); if (message.optString("txid").equals(txid) && !message.optString("receipt_hex").isEmpty() && !message.isNull("receipt_hex")) { encoded = message.getString("receipt_hex"); break; } } }
                if (encoded.isEmpty()) throw new Exception("Receipt data is unavailable. Check the payment again.");
                sendMessage(request.getString("chat"), new JSONObject().put("type", "receipt").put("invoice_id", request.getString("invoice_id")).put("receipt_hex", encoded)); flushOutbox(); return view();
            }
            // ---- Gift Cards tab (iOS 211 parity; internal edition until the owner approves it) ----
            case "gift_new_key": {
                // A brand-new key for one gift card or paper wallet. Returned to the page's memory for that screen only;
                // never saved here. The page seals it (gift card) or prints it (paper wallet).
                requireGiftCards();
                byte[] key = new byte[32]; new SecureRandom().nextBytes(key);
                StringBuilder hex = new StringBuilder(); for (byte b : key) hex.append(String.format(java.util.Locale.ROOT, "%02x", b)); java.util.Arrays.fill(key, (byte) 0);
                String keyHex = hex.toString();
                return new JSONObject().put("key", keyHex).put("address", deriveAccount(keyHex, 0));
            }
            case "gift_address": {
                requireGiftCards();
                String keyHex = request.optString("key");
                if (!keyHex.matches("[0-9a-f]{64}")) throw new Exception("That isn't a 64-character key.");
                return new JSONObject().put("address", deriveAccount(keyHex, 0));
            }
            case "gift_cards": {
                requireGiftCards();
                JSONObject list = new JSONObject().put("cards", giftCardList());
                if (data.has("seed_hex") && !watchMode()) list.put("root", giftRoot()); // Take back shows only for this wallet's cards
                return list;
            }
            case "gift_card_save": {
                // Public facts only: amount, design, For, From, message, the dollar value when made and the card's address.
                // Never a key, code or link. Designs are the website's keys (gift-themes.js).
                requireGiftCards();
                String address = request.optString("address"), micro = request.optString("micro"), design = request.optString("design");
                long usdCents = request.optLong("usd_cents", 0);
                if (!WalletKeys.validAddress(address) || !micro.matches("[0-9]{1,17}") || !design.matches(GIFT_DESIGNS) || usdCents < 0 || usdCents > 100_000_000L) throw new Exception("Couldn't save the card.");
                JSONObject card = new JSONObject().put("address", address).put("micro", micro).put("design", design)
                    .put("to", clip(request.optString("to"), 30)).put("from", clip(request.optString("from"), 30)).put("message", clip(request.optString("message"), 80))
                    .put("usd_cents", usdCents).put("created_ms", System.currentTimeMillis());
                // Cards made from this wallet (iOS 214) keep their number and wallet so they can be taken back.
                if (request.has("index")) {
                    long index = request.optLong("index", -1); String root = request.optString("root");
                    if (index < 0 || index > GiftCardKeys.MAX || !WalletKeys.validAddress(root)) throw new Exception("Couldn't save the card.");
                    card.put("index", index).put("root", root);
                }
                if (request.optBoolean("one_step")) card.put("one_step", true);
                // iOS 225: a card made in the app is saved as not funded until its funding payment is sent from here.
                if (request.optBoolean("unfunded")) card.put("unfunded", true);
                JSONArray list = giftCardList(), next = new JSONArray().put(card);
                for (int i = 0; i < list.length(); i++) {
                    JSONObject old = list.getJSONObject(i); // saving again (Find unclaimed) keeps what this phone knows
                    if (address.equals(old.optString("address")) && old.has("fund_txid")) { card.put("fund_txid", old.getString("fund_txid")); card.remove("unfunded"); }
                }
                for (int i = 0; i < list.length() && next.length() < 50; i++) if (!address.equals(list.getJSONObject(i).optString("address"))) next.put(list.getJSONObject(i));
                data.put("gift_cards", next); store.save(data); return new JSONObject().put("cards", next);
            }
            case "gift_card_funded": {
                // The funding payment to a card was sent from this phone (iOS 225): no second Fund button.
                requireGiftCards();
                String address = request.optString("address"), txid = request.optString("txid");
                if (!WalletKeys.validAddress(address) || !txid.matches("[0-9a-f]{64}")) throw new Exception("Couldn't update the card.");
                JSONArray list = giftCardList();
                for (int i = 0; i < list.length(); i++) {
                    JSONObject card = list.getJSONObject(i);
                    if (!address.equals(card.optString("address"))) continue;
                    card.put("fund_txid", txid).remove("unfunded");
                    if (request.has("micro") && request.optString("micro").matches("[0-9]{1,17}")) card.put("micro", request.getString("micro"));
                }
                data.put("gift_cards", list); store.save(data); return new JSONObject().put("cards", list);
            }
            case "wallet_link_open": requireWalletLink(); return WalletLinkHub.open(request.optString("text"));
            case "wallet_link_accept": requireWalletLink(); return WalletLinkHub.accept(request.optString("sid"), request.optBoolean("allow_trades"), request.optBoolean("allow_payments"));
            case "wallet_link_trades": {
                // Per-site switch for transfer approvals; turning it on needs a fresh approval (it lets a site ask to move assets).
                requireWalletLink();
                String origin = request.optString("origin");
                if (!WalletLinkHub.isConnected(origin) && !WalletLink.originOk(origin)) throw new Exception("Unknown site.");
                if (request.optBoolean("enabled")) confirmUser("Allow transfer approvals from " + WalletLink.host(origin));
                WalletLinkHub.setTrades(origin, request.optBoolean("enabled")); return view();
            }
            case "wallet_link_payments": {
                // 17 Dec (§2): per-site switch for plain NOID payment requests; turning it on needs a fresh approval.
                requireWalletLink();
                String origin = request.optString("origin");
                if (!WalletLinkHub.isConnected(origin) && !WalletLink.originOk(origin)) throw new Exception("Unknown site.");
                if (request.optBoolean("enabled")) confirmUser("Allow payment requests from " + WalletLink.host(origin));
                WalletLinkHub.setPayments(origin, request.optBoolean("enabled")); return view();
            }
            case "wallet_link_request_done": requireWalletLink(); WalletLinkHub.finishRequest(request.optString("id"), request.optString("txid", null), request.optString("burn_name", null)); return view();
            // 19 Dec (owner: "Ask in the moment", as iOS 119): "Allow payment requests from <site>?" Allow and review / Not now.
            // The payment itself still needs the normal Send review and its screen lock or app code.
            case "wallet_link_payments_ask": requireWalletLink(); WalletLinkHub.answerPaymentsAsk(request.optString("id"), request.optBoolean("allow")); return view();
            case "wallet_link_cancel": requireWalletLink(); WalletLinkHub.cancel(); return view();
            case "wallet_link_lock_time": requireWalletLink(); WalletLinkHub.setLockSeconds(request.getLong("seconds")); return view(); // 14 Dec: Disconnect sites when locked
            case "wallet_link_disconnect": requireWalletLink(); WalletLinkHub.disconnect(request.optString("sid"), true); return view();
            case "wallet_link_answer": requireWalletLink(); WalletLinkHub.answerAsk(request.optString("id"), request.optBoolean("approve")); return view();
            case "wallet_link_notice_clear": requireWalletLink(); WalletLinkHub.clearNotice(); return view();
            case "wallet_link_back": {
                // "Back to <site>" (one-tap design rule 6): only the page the site gave, on exactly the linked origin.
                requireWalletLink();
                String back = WalletLinkHub.backUrl(request.optString("sid"));
                if (back == null) throw new Exception("There's no page to go back to.");
                WalletLinkHub.clearNotice();
                runOnUiThread(() -> { try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(back)).addCategory(Intent.CATEGORY_BROWSABLE)); } catch (Exception ignored) { } });
                return view();
            }
            case "wallet_balance_save": {
                // Peer review 8 Dec (iOS AF-04): the Wallets page's last verified balance per wallet is kept in the
                // Keystore-encrypted store. Address, balance and block only (SavedBalances).
                JSONObject next = SavedBalances.save(data.optJSONObject("saved_balances"), request);
                if (next != null) { data.put("saved_balances", next); store.save(data); }
                return new JSONObject().put("saved", next != null);
            }
            case "gift_card_remove": {
                requireGiftCards();
                JSONArray list = giftCardList(), next = new JSONArray();
                for (int i = 0; i < list.length(); i++) if (!request.optString("address").equals(list.getJSONObject(i).optString("address"))) next.put(list.getJSONObject(i));
                data.put("gift_cards", next); store.save(data); return new JSONObject().put("cards", next);
            }
            case "secure_screen": {
                // While a key, claim code or paper wallet is on screen: no screenshots and a blank Recents preview.
                requireGiftCards();
                boolean on = request.optBoolean("on");
                runOnUiThread(() -> { secretOnScreen = on; if (on) getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE); else applyCapturePolicy(); });
                return new JSONObject().put("on", on);
            }
            case "gift_compose": {
                // Email or Text a gift card (or its claim code) from the giver's own apps, with the website's wording. The
                // address or number only fills in the draft; nothing is saved or sent by Parano1d.
                requireGiftCards();
                String kind = request.optString("kind"), to = request.optString("to").trim(), body = request.optString("body"), subject = clip(request.optString("subject"), 120);
                if (body.isEmpty() || body.length() > 4000) throw new Exception("Nothing to send.");
                Intent draft;
                if (kind.equals("email")) {
                    if (!to.isEmpty() && !to.matches("[^\\s@<>\"',;]{1,64}@[^\\s@<>\"',;]{1,190}\\.[A-Za-z]{2,24}")) throw new Exception("Check the email address.");
                    draft = new Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:")).putExtra(Intent.EXTRA_SUBJECT, subject).putExtra(Intent.EXTRA_TEXT, body);
                    if (!to.isEmpty()) draft.putExtra(Intent.EXTRA_EMAIL, new String[] { to });
                } else if (kind.equals("sms")) {
                    if (!to.isEmpty() && !to.matches("\\+?[0-9]{7,15}")) throw new Exception("Check the mobile number.");
                    draft = new Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + to)).putExtra("sms_body", body);
                } else throw new Exception("Choose Email or Text.");
                final Intent open = draft;
                runOnUiThread(() -> { try { startActivity(open); } catch (android.content.ActivityNotFoundException none) { android.widget.Toast.makeText(this, I18n.t(kind.equals("email") ? "Set up an email app to send this." : "Set up a messages app to send this."), android.widget.Toast.LENGTH_SHORT).show(); } });
                return new JSONObject().put("opening", true);
            }
            case "print_html": {
                // Prints a page the app built (gift card or paper wallet) through Android's print dialog. Rendered in
                // memory by an offscreen WebView with no network, no scripts and no file access; nothing is written to storage.
                requireGiftCards();
                String html = request.optString("html"), name = clip(request.optString("name"), 60);
                if (html.isEmpty() || html.length() > 400_000) throw new Exception("Nothing to print.");
                runOnUiThread(() -> printHtml(html, name.isEmpty() ? "Parano1d" : name));
                return new JSONObject().put("printing", true);
            }
            case "paste_text": {
                // The claim screen's Paste button (iOS 225): reads the clipboard only when tapped; the page picks the code out.
                final String[] got = { "" }; final java.util.concurrent.CountDownLatch read = new java.util.concurrent.CountDownLatch(1);
                runOnUiThread(() -> { try {
                    ClipboardManager clipboard = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                    ClipData clip = clipboard == null ? null : clipboard.getPrimaryClip();
                    if (clip != null && clip.getItemCount() > 0 && clip.getItemAt(0).getText() != null) got[0] = clip.getItemAt(0).getText().toString();
                } catch (Exception ignored) { } finally { read.countDown(); } });
                read.await(3, java.util.concurrent.TimeUnit.SECONDS);
                String text = got[0].length() > 400 ? got[0].substring(0, 400) : got[0];
                return new JSONObject().put("text", text);
            }
            case "copy": {
                String text = request.getString("text"); runOnUiThread(() -> {
                    ClipboardManager clipboard = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                    ClipData clip = ClipData.newPlainText("Parano1d", text);
                    if (android.os.Build.VERSION.SDK_INT >= 33) { android.os.PersistableBundle extras = new android.os.PersistableBundle(); extras.putBoolean(android.content.ClipDescription.EXTRA_IS_SENSITIVE, true); clip.getDescription().setExtras(extras); }
                    clipboard.setPrimaryClip(clip);
                    // Like iOS: copied addresses and keys expire from the clipboard.
                    new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(() -> { try { ClipData current = clipboard.getPrimaryClip(); if (current != null && current.getItemCount() > 0 && text.contentEquals(current.getItemAt(0).coerceToText(this)) && android.os.Build.VERSION.SDK_INT >= 28) clipboard.clearPrimaryClip(); } catch (RuntimeException ignored) {} }, 120_000);
                }); return new JSONObject().put("copied", true).put("expires_seconds", 120);
            }
            case "gift_share_image": {
                // iOS 226: a made gift card's front as a PNG plus the message. Public facts only (the page drew it); a
                // temporary file with a read-only grant, replaced each time.
                requireGiftCards();
                String text = request.getString("text"), subject = clip(request.optString("subject"), 120), encoded = request.optString("png_base64");
                if (encoded.length() > 12_000_000) throw new Exception("The card picture is too large to share.");
                byte[] png = android.util.Base64.decode(encoded, android.util.Base64.DEFAULT);
                if (png.length < 8 || (png[0] & 0xff) != 0x89 || png[1] != 'P' || png[2] != 'N' || png[3] != 'G') throw new Exception("Couldn't make the card picture.");
                File dir = new File(getCacheDir(), "shared"); dir.mkdirs();
                File[] old = dir.listFiles(); if (old != null) for (File f : old) if (f.getName().startsWith("gift-card")) f.delete();
                File file = new File(dir, "gift-card.png"); java.nio.file.Files.write(file.toPath(), png);
                Uri uri = androidx.core.content.FileProvider.getUriForFile(this, getPackageName() + ".shared", file);
                Intent send = new Intent(Intent.ACTION_SEND).setType("image/png").putExtra(Intent.EXTRA_STREAM, uri).putExtra(Intent.EXTRA_TEXT, text)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                send.setClipData(ClipData.newRawUri("", uri));
                if (!subject.isEmpty()) send.putExtra(Intent.EXTRA_SUBJECT, subject);
                runOnUiThread(() -> startActivity(Intent.createChooser(send, "Share gift card").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))); return new JSONObject().put("shared", true);
            }
            case "social_share_image": {
                // 20 Dec (handoff-all-1220-social-share-card-image, owner: "Attach the card image"): Social's stats card
                // (public X data the page drew) plus the share text, through the system share sheet. The person picks X or
                // anything else and posts there; the app never posts. A temporary file with a read-only grant, replaced each time.
                String text = clip(request.getString("text"), 600), encoded = request.optString("png_base64");
                if (encoded.length() > 12_000_000) throw new Exception("The card picture is too large to share.");
                byte[] png = android.util.Base64.decode(encoded, android.util.Base64.DEFAULT);
                if (png.length < 8 || (png[0] & 0xff) != 0x89 || png[1] != 'P' || png[2] != 'N' || png[3] != 'G') throw new Exception("Couldn't make the card picture.");
                File dir = new File(getCacheDir(), "shared"); dir.mkdirs();
                File[] old = dir.listFiles(); if (old != null) for (File f : old) if (f.getName().startsWith("social-card")) f.delete();
                File file = new File(dir, "social-card.png"); java.nio.file.Files.write(file.toPath(), png);
                Uri uri = androidx.core.content.FileProvider.getUriForFile(this, getPackageName() + ".shared", file);
                Intent send = new Intent(Intent.ACTION_SEND).setType("image/png").putExtra(Intent.EXTRA_STREAM, uri).putExtra(Intent.EXTRA_TEXT, text)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                send.setClipData(ClipData.newRawUri("", uri));
                runOnUiThread(() -> startActivity(Intent.createChooser(send, "Share").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))); return new JSONObject().put("shared", true);
            }
            case "share": {
                String text = request.getString("text"), subject = clip(request.optString("subject"), 120);
                Intent send = new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text);
                if (!subject.isEmpty()) send.putExtra(Intent.EXTRA_SUBJECT, subject);
                runOnUiThread(() -> startActivity(Intent.createChooser(send, "Share"))); return new JSONObject().put("shared", true);
            }
            case "backup_export": {
                pendingBackup = core("backup_encrypt", new JSONObject().put("data", data.toString()).put("password", request.getString("password"))).getString("backup");
                runOnUiThread(() -> { backupPickerActive = true; startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("application/json").putExtra(Intent.EXTRA_TITLE, "paramo1d-backup.json"), 40); });
                return new JSONObject().put("exporting", true);
            }
            default: throw new Exception("Unknown application action");
        }
    }

    private static JSONObject findContact(String id) throws Exception {
        JSONArray contacts = data.getJSONArray("contacts"); for (int i = 0; i < contacts.length(); i++) if (contacts.getJSONObject(i).getString("id").equals(id)) return contacts.getJSONObject(i);
        throw new Exception("Add this contact first");
    }
    /** Seal a request, acceptance or withdrawal to a public card. Not kept as a chat message on this phone. */
    private static void sealRequest(String kind, JSONObject card, String note) throws Exception {
        if (offline()) throw new Exception("Offline mode is on. Reconnect to send.");
        JSONArray relays = data.getJSONObject("settings").optJSONArray("relays");
        if (relays == null || relays.length() == 0) throw new Exception("Turn on Online message delivery in Settings → Chat to send requests.");
        if (!data.has("profile") || data.optString("invite").isEmpty()) throw new Exception("Set up private chat first: Chat → Private.");
        String peer = card.getString("id");
        if (peer.equals(data.getJSONObject("profile").getString("id"))) throw new Exception("That's you.");
        if (ChatInbox.blocked(data, peer)) throw new Exception("You blocked this person. Unblock them first.");
        JSONObject message = new JSONObject().put("type", "text").put("text", ChatRequests.compose(kind, note, data.getString("invite")));
        JSONObject destination = new JSONObject().put("type", "direct").put("contact", card);
        JSONObject envelope = core("seal", new JSONObject().put("sender", data.getJSONObject("profile")).put("destination", destination).put("message", message)).getJSONObject("envelope");
        int envelopeBytes = envelope.toString().getBytes(StandardCharsets.UTF_8).length;
        if (data.getJSONArray("outbox").toString().getBytes(StandardCharsets.UTF_8).length + envelopeBytes > 4 * 1024 * 1024) throw new Exception("Outgoing queue is full. Reconnect before sending more messages.");
        if (kind.equals("request")) ChatRequests.addPending(data, card, System.currentTimeMillis());
        data.getJSONArray("outbox").put(envelope); retainEnvelope(envelope);
    }
    /** On the requester's phone: an "accepted" reply to a request this phone sent, from that same identity and key. */
    private static boolean acceptedReply(JSONObject sender, JSONObject message) throws Exception {
        if (message == null || !"text".equals(message.optString("type"))) return false;
        JSONObject parsed = ChatRequests.parse(message.optString("text"));
        if (parsed == null || !parsed.optString("kind").equals("accepted")) return false;
        JSONObject sent = ChatRequests.pendingCard(data, sender.optString("id"), System.currentTimeMillis());
        if (sent == null || !ChatRequests.matches(sender, sent)) return false;
        JSONObject contact;
        try { contact = core("contact_import", new JSONObject().put("uri", parsed.getString("invitation"))).getJSONObject("contact"); } catch (Exception invalid) { return false; }
        if (!ChatRequests.matches(contact, sent)) return false;
        rememberInvitation(contact, parsed.getString("invitation"));
        ChatRequests.remove(data, sender.getString("id"));
        return true; // the caller then saves them as a contact, as for any accepted sender
    }
    private static String requestKind(String sender) throws Exception {
        JSONArray list = requests().optJSONArray("messages"), mine = new JSONArray();
        for (int i = 0; list != null && i < list.length(); i++) { JSONObject m = list.getJSONObject(i); if (m.optJSONObject("sender") != null && sender.equals(m.getJSONObject("sender").optString("id"))) mine.put(m); }
        String kind = ChatRequests.latestKind(mine); return kind == null ? "" : kind;
    }
    private static JSONArray requestRows() throws Exception {
        JSONArray rows = ChatInbox.requestSummary(requests());
        for (int i = 0; i < rows.length(); i++) rows.getJSONObject(i).put("kind", requestKind(rows.getJSONObject(i).getString("id")));
        return rows;
    }
    private static JSONArray sentRequestRows() throws Exception {
        JSONArray list = ChatRequests.pending(data, System.currentTimeMillis()), rows = new JSONArray();
        for (int i = list.length() - 1; i >= 0; i--) { JSONObject card = list.getJSONObject(i).getJSONObject("card");
            rows.put(new JSONObject().put("id", card.getString("id")).put("name", card.optString("name")).put("sent_ms", list.getJSONObject(i).optLong("sent_ms"))); }
        return rows;
    }
    /** Signed contact cards checked by contact_import, kept with the contact so a device move can carry them signed. */
    private static final java.util.Map<String, String> checkedInvitations = new java.util.HashMap<>();
    private static void rememberInvitation(JSONObject contact, String invitation) {
        if (invitation == null || !invitation.startsWith("paramo1d://contact/") || invitation.length() > 4096) return;
        synchronized (checkedInvitations) { if (checkedInvitations.size() > 64) checkedInvitations.clear(); checkedInvitations.put(contact.optString("id") + "/" + contact.optString("box_key"), invitation); }
    }
    private static String checkedInvitation(String id, String boxKey) { synchronized (checkedInvitations) { return checkedInvitations.remove(id + "/" + boxKey); } }
    private static JSONObject addContact(JSONObject contact) throws Exception {
        String id = contact.getString("id"); if (!id.matches("[0-9a-f]{64}")) throw new Exception("Invalid contact identity");
        if (id.equals(data.getJSONObject("profile").getString("id"))) return view();
        String invitation = checkedInvitation(id, contact.optString("box_key"));
        JSONArray contacts = data.getJSONArray("contacts");
        for (int i = 0; i < contacts.length(); i++) if (contacts.getJSONObject(i).getString("id").equals(id)) {
            if (!contacts.getJSONObject(i).getString("box_key").equals(contact.getString("box_key"))) throw new Exception("This contact's encryption key has changed");
            if (invitation != null && !contacts.getJSONObject(i).has("invitation")) { contacts.getJSONObject(i).put("invitation", invitation); store.save(data); }
            return view();
        }
        if (contacts.length() >= 1000) throw new Exception("Contact limit reached");
        if (invitation != null) contact = new JSONObject(contact.toString()).put("invitation", invitation);
        contacts.put(contact);
        JSONArray promoted = promoteRequests(id);
        store.save(data);
        if (promoted.length() > 0) saveRequests(); // after the main store: a crash can duplicate, never lose
        return view();
    }

    // ---- Audit fixes 177/R1/R2/R3 (the design notes): requests, older messages, fair carry queue ----
    private static SecureStore olderStore, requestStore;
    private static JSONObject requests;
    private static JSONObject readSide(SecureStore side) throws Exception {
        try { return side.read(); }
        catch (SecureStore.Damaged damaged) { side.setAside(); return new JSONObject(); } // a read error is reported, not treated as damage
    }
    static JSONObject requests() throws Exception {
        if (requests == null) {
            if (requestStore == null) requestStore = new SecureStore(application, "requests.pmc", (int) (ChatInbox.REQUEST_BYTES * 2));
            JSONObject loaded = readSide(requestStore); ChatInbox.normalizeRequests(loaded); requests = loaded;
        }
        return requests;
    }
    private static void saveRequests() throws Exception { requests(); requestStore.save(requests); }
    private static SecureStore older() {
        if (olderStore == null) olderStore = new SecureStore(application, "older.pmc", (int) (ChatInbox.OLDER_BYTES + 8L * 1024 * 1024));
        return olderStore;
    }
    private static Set<String> queuedIds() throws Exception {
        Set<String> ids = new HashSet<>(); JSONArray outbox = data.getJSONArray("outbox");
        for (int i = 0; i < outbox.length(); i++) ids.add(outbox.getJSONObject(i).getString("id"));
        return ids;
    }
    /** R1: past a limit the oldest messages move to Older messages, written before the main store. Never refuses. */
    private static void rolloverHistory() throws Exception {
        JSONArray before = data.getJSONArray("messages");
        JSONObject clearedBefore = data.optJSONObject("cleared_messages") == null ? null : new JSONObject(data.getJSONObject("cleared_messages").toString());
        JSONArray moved = ChatInbox.rollover(data, queuedIds(), System.currentTimeMillis());
        if (moved.length() == 0) return;
        try {
            JSONObject saved = readSide(older()); ChatInbox.addOlder(saved, moved); older().save(saved);
            data.put("older_counts", ChatInbox.olderCounts(saved, data)).put("storage_full", false);
        } catch (Exception failed) { data.put("messages", before); if (clearedBefore != null) data.put("cleared_messages", clearedBefore); throw failed; }
    }
    /** 177b: a sender who becomes a contact (from their own invitation) is accepted; their requests move into chat. */
    private static JSONArray promoteRequests(String sender) throws Exception {
        ChatInbox.accept(data, sender);
        JSONArray taken = ChatInbox.takeRequests(requests(), sender);
        JSONArray messages = data.getJSONArray("messages");
        for (int i = 0; i < taken.length(); i++) {
            JSONObject local = taken.getJSONObject(i).put("status", "received");
            if (local.getJSONObject("message").optString("type").equals("transaction")) try { local.put("payment", core("broadcast_preview", new JSONObject().put("intent_hex", local.getJSONObject("message").getString("intent_hex")))); } catch (Exception unreadable) { }
            messages.put(local);
        }
        if (taken.length() > 0) rolloverHistory();
        return taken;
    }
    /** Deletes one sender's requests and remembers their IDs so a resend is ignored. */
    private static void discardRequests(String sender) throws Exception {
        JSONArray taken = ChatInbox.takeRequests(requests(), sender); long now = System.currentTimeMillis();
        for (int i = 0; i < taken.length(); i++) ChatInbox.tombstone(data, taken.getJSONObject(i).getString("id"), now);
        store.save(data); saveRequests();
    }
    /** Removes older messages (by ID or a whole conversation) and remembers their IDs. */
    private static void removeOlder(Set<String> ids, String chat) throws Exception {
        java.io.File file = new java.io.File(application.getFilesDir(), "older.pmc");
        if (!file.exists()) return;
        JSONObject saved = readSide(older());
        Set<String> removed = ChatInbox.removeOlder(saved, ids, chat); long now = System.currentTimeMillis();
        for (String id : removed) ChatInbox.tombstone(data, id, now);
        older().save(saved);
        data.put("older_counts", ChatInbox.olderCounts(saved, data));
    }
    private static void markStorageFull() throws Exception {
        boolean first = !data.optBoolean("storage_full"); data.put("storage_full", true);
        if (!first) return;
        MainActivity activity = active.get();
        if (activity != null && activity.visible && activity.appLock != null && !activity.appLock.needsUnlock()) return;
        try {
            android.app.NotificationManager manager = application.getSystemService(android.app.NotificationManager.class);
            if (!manager.areNotificationsEnabled()) return;
            manager.createNotificationChannel(new android.app.NotificationChannel("storage", I18n.t("Chat storage"), android.app.NotificationManager.IMPORTANCE_DEFAULT));
            Intent intent = new Intent(application, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            android.app.PendingIntent open = android.app.PendingIntent.getActivity(application, 2000001, intent, android.app.PendingIntent.FLAG_UPDATE_CURRENT | android.app.PendingIntent.FLAG_IMMUTABLE);
            manager.notify("storage", 1, new android.app.Notification.Builder(application, "storage").setSmallIcon(R.drawable.ic_message)
                .setContentTitle(I18n.t("Chat storage is full")).setContentText(I18n.t("Open Parano1d to choose which chats to clear."))
                .setContentIntent(open).setAutoCancel(true).setOnlyAlertOnce(true).build());
        } catch (RuntimeException unavailable) { }
    }
    private static void reserveStorage(int bytes) throws Exception {
        try { store.reserveRoom(bytes); }
        catch (SecureStore.Full full) { markStorageFull(); throw full; }
    }
    private static void sendMessage(String chat, JSONObject message) throws Exception {
        if(!publicChatEnabled && !chat.startsWith("d:")) throw new Exception("Community chat is off. Turn on public chat in Settings.");
        JSONObject destination;
        if (chat.equals("g:parano1d")) destination = new JSONObject().put("type", "group").put("room", "parano1d");
        else if (chat.startsWith("d:")) destination = new JSONObject().put("type", "direct").put("contact", findContact(chat.substring(2)));
        else throw new Exception("Unknown conversation");
        JSONObject payment = message.optString("type").equals("transaction") ? core("broadcast_preview", new JSONObject().put("intent_hex", message.getString("intent_hex"))) : null;
        JSONObject envelope = core("seal", new JSONObject().put("sender", data.getJSONObject("profile")).put("destination", destination).put("message", message)).getJSONObject("envelope");
        int envelopeBytes = envelope.toString().getBytes(StandardCharsets.UTF_8).length;
        if (data.getJSONArray("outbox").toString().getBytes(StandardCharsets.UTF_8).length + envelopeBytes > 4 * 1024 * 1024) throw new Exception("Outgoing queue is full. Reconnect before sending more messages.");
        reserveStorage(Math.multiplyExact(4,envelopeBytes));
        JSONObject local = new JSONObject().put("id", envelope.getString("id")).put("chat", chat).put("sender", data.getJSONObject("profile")).put("message", message).put("created_ms", System.currentTimeMillis()).put("status", "queued");
        if (payment != null) local.put("payment", payment);
        if (chat.startsWith("d:") && !message.optString("type").equals("relay_update")) local.put("envelope", envelope); // kept so a move can carry it signed
        if (!message.optString("type").equals("relay_update")) data.getJSONArray("messages").put(local);
        else recordObservation(local);
        if (chat.startsWith("d:")) ChatInbox.accept(data, chat.substring(2)); // replying accepts
        data.getJSONArray("outbox").put(envelope); rolloverHistory(); store.save(data);
        retainEnvelope(envelope); NearbyService.offer(envelope);
    }
    private static void flushOutbox() throws Exception {
        queueDelivery();
    }
    private static void poll() throws Exception {
        if (offline()) return; // Offline mode: no relay, inbox or chain requests (nearby Bluetooth is separate).
        if (data.optBoolean("protected_route") && !pendingProtection && !tunnelStarting && !data.getJSONObject("chain").optBoolean("running") && !tunnelState.optBoolean("connected") && System.currentTimeMillis() >= nextProtectionAttempt) beginProtection();
        // iOS 55/251: an approved payment that hasn't reached the network goes first, before relay and inbox work.
        retryPendingPayments(false);
        queueDelivery();
        queueInbox();
        scheduleObservations();
    }
    private static long lastBridgeRun;
    private static final java.util.Map<String, Integer> bridgeAttempts = new java.util.HashMap<>();
    private static Set<String> bridgedIds() throws Exception {
        Set<String> ids = new HashSet<>(); JSONArray list = data.optJSONArray("bridged_ids");
        for (int i = 0; list != null && i < list.length(); i++) ids.add(list.getString(i));
        return ids;
    }
    private static void rememberBridged(String id) throws Exception {
        JSONArray list = data.optJSONArray("bridged_ids"); if (list == null) { list = new JSONArray(); data.put("bridged_ids", list); }
        list.put(id); while (list.length() > MeshBridge.REMEMBERED) list.remove(0);
    }
    private static void queueDelivery() throws Exception {
        if (deliveryBusy || tunnelStarting) return;
        if (data.getJSONArray("outbox").length() == 0) return;
        JSONObject snapshot = new JSONObject();
        for (String key : new String[]{"settings", "cursors", "outbox", "profile", "seed_hex"}) snapshot.put(key, data.get(key));
        // iOS 61 mesh bridge: this phone's own packets go as before; packets carried for others are handed to the relay a
        // few at a time (MeshBridge), each once, three tries at most.
        JSONArray allowed = ChatPolicy.envelopes(data.getJSONArray("outbox"),!publicChatEnabled), chosen = new JSONArray();
        String ownId = ChatInbox.ownId(data); long bridgeNow = System.currentTimeMillis(); java.util.List<JSONObject> carried = new java.util.ArrayList<>();
        for (int i = 0; i < allowed.length(); i++) { JSONObject e = allowed.getJSONObject(i); if (ownId.equals(ChatInbox.envelopeSender(e))) { if (chosen.length() < 8) chosen.put(e); } else carried.add(e); }
        final Set<String> bridging = new HashSet<>();
        // iOS 65 review fix 3: Parano1d mode means server use only for your own private chat, so strangers' packets wait.
        if (!carried.isEmpty() && !data.optBoolean("paranoid_mode") && MeshBridge.due(lastBridgeRun, bridgeNow)) {
            java.util.List<String> ids = MeshBridge.pending(carried, bridgedIds(), bridgeAttempts, bridgeNow);
            if (!ids.isEmpty()) lastBridgeRun = bridgeNow;
            for (JSONObject e : carried) if (ids.contains(e.optString("id"))) { chosen.put(e); bridging.add(e.optString("id")); bridgeAttempts.merge(e.optString("id"), 1, Integer::sum); }
        }
        snapshot.put("outbox", chosen);
        if(snapshot.getJSONArray("outbox").length()==0)return;
        final JSONObject frozen = new JSONObject(snapshot.toString()); deliveryBusy = true;
        deliveryWorker.execute(() -> {
            Set<String> delivered = new HashSet<>(), expired = new HashSet<>();
            try {
                JSONArray relays = frozen.getJSONObject("settings").getJSONArray("relays"); JSONArray outbox = frozen.getJSONArray("outbox");
                for (int j = 0; j < relays.length(); j++) {
                    String relay = relays.getString(j);
                    for (int i = 0; i < Math.min(outbox.length(), 12); i++) {
                        JSONObject envelope = outbox.getJSONObject(i);
                        if(!ChatPolicy.allows(envelope,!publicChatEnabled)) continue;
                        if (envelope.getJSONObject("data").getLong("expires_ms") <= System.currentTimeMillis()) { expired.add(envelope.getString("id")); continue; }
                        try { http(relay, "/v1/messages", envelope, null); delivered.add(envelope.getString("id")); } catch (Exception unavailable) { if (BuildConfig.DEBUG) android.util.Log.d("Paramo1dConnection", unavailable.getClass().getSimpleName() + ": " + unavailable.getMessage()); break; }
                    }
                }
            } catch (Exception unavailable) { }
            chatWorker.execute(() -> { try {
                JSONArray remaining = new JSONArray(), outbox = data.getJSONArray("outbox");
                for (String id : bridging) if (delivered.contains(id)) { rememberBridged(id); bridgeAttempts.remove(id); }
                for (int i = 0; i < outbox.length(); i++) {
                    JSONObject envelope = outbox.getJSONObject(i); String id = envelope.getString("id");
                    // A carried packet out of tries leaves the relay queue; it is still carried over Bluetooth.
                    boolean givenUp = bridging.contains(id) && !delivered.contains(id) && bridgeAttempts.getOrDefault(id, 0) >= MeshBridge.MAX_ATTEMPTS;
                    if (!delivered.contains(id) && !expired.contains(id) && !givenUp) remaining.put(envelope);
                }
                if (bridgeAttempts.size() > 600) bridgeAttempts.clear();
                data.put("outbox", remaining);
                JSONArray messages = data.getJSONArray("messages");
                for (int i = 0; i < messages.length(); i++) { JSONObject message = messages.getJSONObject(i); if (delivered.contains(message.getString("id"))) message.put("status", "sent"); if (expired.contains(message.getString("id"))) message.put("status", "expired"); }
                if (!delivered.isEmpty() || !expired.isEmpty()) store.save(data);
                publishView();
            } catch (Exception ignored) { } finally { deliveryBusy = false; if (!delivered.isEmpty() || !expired.isEmpty()) try { queueDelivery(); } catch (Exception ignored) {} } });
        });
    }
    /** iOS 64: when Offline mode turns off or the app returns to the front, the room reloads at once; a request from
     *  before the drop can't hold it busy (its result is dropped by generation); an empty room is tried once more 2.5 s on. */
    private static volatile long inboxStartedGeneration = -1;
    static void reloadRoom(boolean dropOld) {
        try { chatWorker.execute(() -> { try {
            if (data == null || offline() || !data.has("profile")) return;
            if (dropOld && inboxBusy && inboxStartedGeneration == connectionGeneration) connectionGeneration++; // its answer is stale now
            nextInboxAttempt = 0; queueInbox();
        } catch (Exception ignored) { } }); } catch (RuntimeException busy) { }
        new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(() -> { try { chatWorker.execute(() -> { try {
            if (data == null || offline()) return;
            boolean empty = true; JSONArray list = data.getJSONArray("messages");
            for (int i = 0; i < list.length() && empty; i++) empty = !"g:parano1d".equals(list.getJSONObject(i).optString("chat"));
            if (empty) { nextInboxAttempt = 0; queueInbox(); }
        } catch (Exception ignored) { } }); } catch (RuntimeException busy) { } }, 2500);
    }
    private static void queueInbox() throws Exception {
        // A request started before a reconnect (older generation) no longer holds the room: a fresh one may queue behind it.
        if (inboxBusy && inboxStartedGeneration == connectionGeneration || tunnelStarting || System.currentTimeMillis() < nextInboxAttempt) return;
        if (inboxBusy && inboxWorker instanceof ThreadPoolExecutor && ((ThreadPoolExecutor) inboxWorker).getQueue().size() > 0) return;
        inboxStartedGeneration = connectionGeneration;
        JSONObject snapshot = new JSONObject();
        for (String key : new String[]{"settings", "cursors", "profile", "seed_hex", "connection", "paranoid_mode"}) snapshot.put(key, data.get(key));
        final JSONObject frozen = new JSONObject(snapshot.toString()); inboxBusy = true;
        final long generation = connectionGeneration;
        inboxWorker.execute(() -> {
            JSONArray pages = new JSONArray(); boolean online = false, streaming = false, networkFailed=false;
            try {
                JSONArray relays = frozen.getJSONObject("settings").getJSONArray("relays");
                for (int j = 0; j < relays.length(); j++) {
                    String relay = relays.getString(j), contact = frozen.getJSONObject("profile").getString("id");
                    JSONObject cursors = frozen.getJSONObject("cursors");
                    if(frozen.optBoolean("paranoid_mode")) {
                        String path="/v1/inbox/"+contact+"?after="+cursors.optLong(relay+"|inbox",0)+"&limit=30";
                        try {
                            JSONObject auth=nativeResult(new JSONObject().put("op","read_auth").put("path",path).put("seed_hex",frozen.getString("seed_hex")).put("now_ms",System.currentTimeMillis()));
                            pages.put(new JSONObject().put("relay",relay).put("scope","inbox").put("authenticated",true).put("page",http(relay,path,null,auth)));
                            online=true;
                        } catch(Exception unavailable) {networkFailed|=transportFailure(unavailable);}
                        continue;
                    }
                    String path = "/v1/sync/" + contact + "?group_after=" + cursors.optLong(relay + "|g:parano1d", 0) + "&inbox_after=" + cursors.optLong(relay + "|inbox", 0) + "&wait_ms=" + (online || !frozen.getJSONObject("connection").optBoolean("online") ? 0 : 10000);
                    try {
                        JSONObject auth = nativeResult(new JSONObject().put("op", "read_auth").put("path", path).put("seed_hex", frozen.getString("seed_hex")).put("now_ms", System.currentTimeMillis()));
                        JSONObject both = http(relay, path, null, auth);
                        pages.put(new JSONObject().put("relay", relay).put("scope", "g:parano1d").put("authenticated", false).put("page", both.getJSONObject("group")));
                        pages.put(new JSONObject().put("relay", relay).put("scope", "inbox").put("authenticated", true).put("page", both.getJSONObject("inbox")));
                        online = true; streaming = true;
                    } catch (Exception unavailable) {
                        networkFailed |= transportFailure(unavailable);
                        if (!String.valueOf(unavailable.getMessage()).contains("404")) continue;
                        for (String scope : new String[]{"g:parano1d", "inbox"}) {
                            boolean authenticated = scope.equals("inbox");
                            String endpoint = authenticated ? "/v1/inbox/" + contact : "/v1/groups/parano1d/messages";
                            String legacyPath = endpoint + "?after=" + cursors.optLong(relay + "|" + scope, 0) + "&limit=30";
                            JSONObject auth = authenticated ? nativeResult(new JSONObject().put("op", "read_auth").put("path", legacyPath).put("seed_hex", frozen.getString("seed_hex")).put("now_ms", System.currentTimeMillis())) : null;
                            try { pages.put(new JSONObject().put("relay", relay).put("scope", scope).put("authenticated", authenticated).put("page", http(relay, legacyPath, null, auth))); online = true; } catch (Exception ignored) { }
                        }
                    }
                }
            } catch (Exception unavailable) { }
            // Open (decrypt and verify) each new envelope here, on the network worker, so a page of community messages
            // never holds the chat/state queue for tens of seconds. Kept by object identity, never in the relay's JSON,
            // so a relay can't supply its own "opened" result; anything not opened here is opened as before.
            final java.util.Map<JSONObject, JSONObject> opened = new java.util.IdentityHashMap<>();
            for (int p = 0; p < pages.length(); p++) {
                JSONObject fetched = pages.optJSONObject(p) == null ? null : pages.optJSONObject(p).optJSONObject("page");
                JSONArray deliveries = fetched == null ? null : fetched.optJSONArray("messages");
                for (int i = 0; deliveries != null && i < deliveries.length() && i < 200; i++) {
                    JSONObject envelope = deliveries.optJSONObject(i) == null ? null : deliveries.optJSONObject(i).optJSONObject("envelope");
                    if (envelope == null || generation != connectionGeneration) continue;
                    try {
                        JSONObject result = nativeResult(new JSONObject().put("op", "open").put("envelope", envelope).put("seed_hex", frozen.optString("seed_hex")).put("now_ms", System.currentTimeMillis()));
                        JSONObject message = result.optJSONObject("message");
                        // A payment message's preview (the slowest part) is worked out here too.
                        if (message != null && "transaction".equals(message.optString("type")))
                            result.put("payment_preview", nativeResult(new JSONObject().put("op", "broadcast_preview").put("intent_hex", message.getString("intent_hex")).put("now_ms", System.currentTimeMillis())));
                        opened.put(envelope, result);
                    } catch (Exception notNow) { }
                }
            }
            final boolean connected = online, immediate = streaming, transportFailed=networkFailed;
            chatWorker.execute(() -> { if (generation == inboxStartedGeneration) inboxBusy = false;
                if (generation != connectionGeneration) { if (generation == inboxStartedGeneration) { nextInboxAttempt = 0; try { queueInbox(); } catch (Exception ignored) {} } return; }
                try {
                boolean reconnected = connected && (!data.has("connection") || !data.getJSONObject("connection").optBoolean("online"));
                boolean changed = !data.has("connection") || data.getJSONObject("connection").optBoolean("online") != connected;
                for (int i = 0; i < pages.length(); i++) {
                    JSONObject page = pages.getJSONObject(i); changed |= page.getJSONObject("page").getJSONArray("messages").length() > 0;
                    receivePage(page.getString("relay"), page.getString("scope"), page.getBoolean("authenticated"), page.getJSONObject("page"), opened);
                }
                if (changed) rolloverHistory();
                if(connected) connectionAdvisor.chatConnected();else if(transportFailed) connectionAdvisor.chatFailed(System.currentTimeMillis());
                data.put("connection", new JSONObject().put("online", connected));
                if (connected) retryPendingPayments(reconnected);
                if (changed) store.save(data);
                publishView();
            } catch (Exception ignored) { } finally {
                inboxBusy = false; long delay = data.optBoolean("storage_full") ? 30000 : connected && immediate ? 100 : connected ? 2000 : 5000; nextInboxAttempt = System.currentTimeMillis() + delay;
                if (visible || DeliveryService.isRunning()) deliveryTimer.postDelayed(MainActivity::deliveryPoll, delay);
            } });
        });
    }
    private static void receivePage(String relay, String scope, boolean authenticated, JSONObject page, java.util.Map<JSONObject, JSONObject> preopened) throws Exception {
        if(!publicChatEnabled && !authenticated)return;
        String cursorKey = relay + "|" + scope; JSONObject cursors = data.getJSONObject("cursors");
        long processed = cursors.optLong(cursorKey);
        if (page.getLong("cursor") < cursors.optLong(cursorKey)) throw new Exception("Relay cursor moved backwards");
        JSONArray deliveries = page.getJSONArray("messages");
        if (deliveries.length() == 0) return;
        Set<String> known = new HashSet<>();
        known.addAll(ChatHistory.clearedIds(data, System.currentTimeMillis()));
        for (String key : new String[]{"messages", "observations"}) { JSONArray list = data.getJSONArray(key); for (int i = 0; i < list.length(); i++) known.add(list.getJSONObject(i).getString("id")); }
        for (int i = 0; i < deliveries.length(); i++) {
            JSONObject envelope = deliveries.getJSONObject(i).getJSONObject("envelope");
            if (known.contains(envelope.getString("id"))) { processed = deliveries.getJSONObject(i).getLong("cursor"); continue; }
            try {
                JSONObject destination = envelope.getJSONObject("data").getJSONObject("destination");
                if (authenticated) { if (!destination.getString("type").equals("direct") || !destination.getJSONObject("contact").getString("id").equals(data.getJSONObject("profile").getString("id"))) continue; }
                else if (!destination.getString("type").equals("group") || !destination.getString("room").equals("parano1d")) continue;
                JSONObject early = preopened.get(envelope);
                JSONObject opened = early != null ? early : core("open", new JSONObject().put("envelope", envelope));
                JSONObject sender = opened.getJSONObject("sender"); String chat = scope;
                if (authenticated) {
                    // Audit 177: one gate before anything is saved. Blocked: dropped (ID remembered), the cursor still advances.
                    // Not accepted: Message requests (no notification, no Wear, no unread count).
                    String route = ChatInbox.decide(data, sender.getString("id"));
                    if (route.equals(ChatInbox.REQUEST) && acceptedReply(sender, opened.optJSONObject("message"))) route = ChatInbox.ACCEPT;
                    else if (route.equals(ChatInbox.REQUEST) && !data.optBoolean("allow_chat_requests", true)) route = ChatInbox.DROP;
                    if (!route.equals(ChatInbox.ACCEPT)) {
                        String messageId = opened.getString("id");
                        if (route.equals(ChatInbox.REQUEST) && !opened.getJSONObject("message").optString("type").equals("relay_update")) {
                            JSONObject request = new JSONObject().put("id", messageId).put("chat", "d:" + sender.getString("id")).put("sender", sender).put("message", opened.getJSONObject("message")).put("created_ms", envelope.getJSONObject("data").getLong("created_ms")).put("status", "request").put("envelope", envelope);
                            if (ChatInbox.addRequest(requests(), request)) saveRequests();
                        } else ChatInbox.tombstone(data, messageId, System.currentTimeMillis());
                        known.add(messageId); processed = deliveries.getJSONObject(i).getLong("cursor"); continue;
                    }
                    addContact(sender); ChatInbox.accept(data, sender.getString("id")); chat = "d:" + sender.getString("id");
                }
                JSONObject local = new JSONObject().put("id", opened.getString("id")).put("chat", chat).put("sender", sender).put("message", opened.getJSONObject("message")).put("created_ms", envelope.getJSONObject("data").getLong("created_ms")).put("status", "received");
                if (chat.startsWith("d:") && !opened.getJSONObject("message").optString("type").equals("relay_update")) local.put("envelope", envelope); // kept so a move can carry it signed
                String key = local.getJSONObject("message").getString("type").equals("relay_update") ? "observations" : "messages";
                if (key.equals("observations")) { reserveStorage(Math.multiplyExact(4,envelope.toString().getBytes(StandardCharsets.UTF_8).length)); recordObservation(local); }
                else {
                    if (local.getJSONObject("message").optString("type").equals("transaction")) local.put("payment", early != null && early.has("payment_preview") ? early.getJSONObject("payment_preview") : core("broadcast_preview", new JSONObject().put("intent_hex", local.getJSONObject("message").getString("intent_hex"))));
                    reserveStorage(Math.multiplyExact(4,envelope.toString().getBytes(StandardCharsets.UTF_8).length));
                    data.getJSONArray(key).put(local);
                    notifyMessage(local);
                }
                retainEnvelope(envelope); NearbyService.offer(envelope);
                known.add(opened.getString("id"));
            } catch (SecureStore.Full full) { markStorageFull(); break; }
            catch (Exception rejected) { }
            processed = deliveries.getJSONObject(i).getLong("cursor");
        }
        cursors.put(cursorKey, processed);
    }

    private void askNotificationPermission() {
        runOnUiThread(() -> {
            if (android.os.Build.VERSION.SDK_INT >= 33 && !notificationPermissionAsked && checkSelfPermission("android.permission.POST_NOTIFICATIONS") != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                notificationPermissionAsked = true; requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 60);
            }
        });
    }
    private static JSONObject chatSafety() throws Exception {
        JSONObject safety = data.optJSONObject("chat_safety");
        if (safety == null) safety = new JSONObject();
        if (!safety.has("blocked")) safety.put("blocked", new JSONArray());
        if (!safety.has("order")) safety.put("order", new JSONArray());
        if (!safety.has("rules_accepted")) safety.put("rules_accepted", false);
        return safety;
    }

    static boolean blockedSender(String id) {
        try { JSONArray blocked = chatSafety().getJSONArray("blocked"); for (int i = 0; i < blocked.length(); i++) if (blocked.getString(i).equals(id)) return true; } catch (Exception ignored) { }
        return false;
    }

    private static void notifyMessage(JSONObject message) {
        try {
            String scope = message.getString("chat");
            if (blockedSender(message.getJSONObject("sender").optString("id"))) return;
            if (scope.startsWith("d:")) WatchBridge.chatUpdate(application, scope);
            MainActivity activity = active.get();
            boolean reading = visible && activity != null && activity.appLock != null && !activity.appLock.needsUnlock() && scope.equals(activeConversation);
            if (!scope.startsWith("d:") || reading || Math.abs(System.currentTimeMillis() - message.getLong("created_ms")) > 120000) return;
            // Settings › Notifications: "New private messages" and "Show alerts while the app is open" (iOS parity).
            if (!WalletAlerts.on(application, WalletAlerts.MESSAGES) || visible && !WalletAlerts.on(application, WalletAlerts.FOREGROUND)) return;
            if (message.getJSONObject("sender").getString("id").equals(data.getJSONObject("profile").getString("id"))) return;
            android.app.NotificationManager manager = application.getSystemService(android.app.NotificationManager.class);
            if (!manager.areNotificationsEnabled()) return;
            manager.createNotificationChannel(new android.app.NotificationChannel("messages", I18n.t("Private messages"), android.app.NotificationManager.IMPORTANCE_DEFAULT));
            int id = 1000 + Math.floorMod(scope.hashCode(),1000000);
            Intent intent = new Intent(application,MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP).putExtra("open_chat",scope);
            android.app.PendingIntent open = android.app.PendingIntent.getActivity(application,id,intent,android.app.PendingIntent.FLAG_UPDATE_CURRENT | android.app.PendingIntent.FLAG_IMMUTABLE);
            if (carMessage(message, scope, id, open, manager)) { WatchBridge.messageEvent(application, scope, message.getJSONObject("sender").optString("name", "Contact")); return; }
            WatchBridge.messageEvent(application, scope, message.getJSONObject("sender").optString("name", "Contact"));
            // Like iOS: alerts never carry message text (it would land in Android's notification history and on bridged watches).
            // iOS 221 wording: the same for every private message, never its text or who sent it.
            String body = "Open the conversation to read it. Message text is never shown in alerts.";
            manager.notify(id,new android.app.Notification.Builder(application,"messages").setLocalOnly(WatchBridge.watchAppSeen).setSmallIcon(R.drawable.ic_message).setContentTitle(I18n.t("New private message")).setContentText(I18n.t(body)).setVisibility(android.app.Notification.VISIBILITY_PRIVATE).setContentIntent(open).setAutoCancel(true).setGroup("paramo1d_messages").build());
        } catch (Exception ignored) { }
    }

    // ---- Android Auto messages (Settings › Voice & car › Android Auto · messages). Builds with the car screen only. ----
    static final String CAR_REPLY_KEY = "car_reply";
    /** The active window counts as unlocked only while the wallet's own auto-lock hasn't run out. */
    private static boolean walletUnlockedNow() {
        MainActivity activity = active.get();
        return activity != null && activity.appLock != null && !activity.appLock.needsUnlock();
    }
    /**
     * Posts the message for Android Auto (sender and text, with Reply and Mark as read) instead of the private alert, but only
     * with "Read new private messages in the car" on, Android Auto connected, Parano1d mode off and the wallet unlocked.
     * Returns false to fall back to the usual alert, which never carries message text.
     */
    private static boolean carMessage(JSONObject message, String scope, int id, android.app.PendingIntent open, android.app.NotificationManager manager) {
        try {
            if (!BuildConfig.CAR_SCREEN || !VoiceControls.carReadMessages(application) || data == null || data.optBoolean("paranoid_mode") || !walletUnlockedNow()) return false;
            JSONObject body = message.getJSONObject("message"), sender = message.getJSONObject("sender");
            String type = body.optString("type"), text;
            if (type.equals("text")) {
                String raw = body.optString("text");
                text = raw.startsWith("Parano1d avatar v1: ") ? "Shared an avatar." : ChatPolicyText.breaksRules(raw) ? "Message hidden by the chat rules." : raw.length() > 1000 ? raw.substring(0, 1000) + "…" : raw;
            } else text = type.equals("transaction") ? "Payment message. Open Parano1d on your phone when you're parked." : "New message.";
            androidx.core.app.Person me = new androidx.core.app.Person.Builder().setName(I18n.t("You")).setKey("me").build();
            androidx.core.app.Person who = new androidx.core.app.Person.Builder().setName(sender.optString("name", "Contact")).setKey(sender.optString("id")).build();
            androidx.core.app.NotificationCompat.MessagingStyle style = new androidx.core.app.NotificationCompat.MessagingStyle(me).addMessage(text, message.optLong("created_ms", System.currentTimeMillis()), who);
            android.content.ComponentName receiver = new android.content.ComponentName(application, "org.parano1d.courier.CarMessageReceiver");
            Intent read = new Intent("org.parano1d.courier.CAR_READ").setComponent(receiver).putExtra("chat", scope).putExtra("notification", id).putExtra("message", message.optString("id"));
            androidx.core.app.NotificationCompat.Action markRead = new androidx.core.app.NotificationCompat.Action.Builder(R.drawable.ic_message, I18n.t("Mark as read"),
                    android.app.PendingIntent.getBroadcast(application, id * 2, read, android.app.PendingIntent.FLAG_UPDATE_CURRENT | android.app.PendingIntent.FLAG_IMMUTABLE))
                .setSemanticAction(androidx.core.app.NotificationCompat.Action.SEMANTIC_ACTION_MARK_AS_READ).setShowsUserInterface(false).build();
            // A safe default for the public version: what the lock screen shows (no sender, no text).
            android.app.Notification hidden = new androidx.core.app.NotificationCompat.Builder(application, "messages").setSmallIcon(R.drawable.ic_message).setContentTitle(I18n.t("New private message")).setContentText(I18n.t("Open Parano1d to read it.")).build();
            androidx.core.app.NotificationCompat.Builder builder = new androidx.core.app.NotificationCompat.Builder(application, "messages")
                .setSmallIcon(R.drawable.ic_message).setStyle(style).setContentIntent(open).setAutoCancel(true).setOnlyAlertOnce(false)
                .setCategory(androidx.core.app.NotificationCompat.CATEGORY_MESSAGE).setVisibility(androidx.core.app.NotificationCompat.VISIBILITY_PRIVATE).setPublicVersion(hidden)
                .setLocalOnly(true).addInvisibleAction(markRead);
            if (VoiceControls.carReplies(application)) {
                Intent reply = new Intent("org.parano1d.courier.CAR_REPLY").setComponent(receiver).putExtra("chat", scope).putExtra("notification", id);
                androidx.core.app.RemoteInput input = new androidx.core.app.RemoteInput.Builder(CAR_REPLY_KEY).setLabel(I18n.t("Reply")).build();
                builder.addAction(new androidx.core.app.NotificationCompat.Action.Builder(R.drawable.ic_message, I18n.t("Reply"),
                        android.app.PendingIntent.getBroadcast(application, id * 2 + 1, reply, android.app.PendingIntent.FLAG_UPDATE_CURRENT | android.app.PendingIntent.FLAG_MUTABLE))
                    .addRemoteInput(input).setSemanticAction(androidx.core.app.NotificationCompat.Action.SEMANTIC_ACTION_REPLY).setShowsUserInterface(false).build());
            }
            manager.notify(id, builder.build());
            return true;
        } catch (Exception unavailable) { return false; }
    }
    /** Mark as read from the car: the conversation is read up to that message on this phone, and the alert goes. */
    static void carMarkRead(android.content.Context context, String chat, int id) {
        context.getSystemService(android.app.NotificationManager.class).cancel(id);
        try { chatWorker.execute(() -> { try {
            if (data == null || !walletUnlockedNow()) return;
            JSONArray messages = data.getJSONArray("messages"); String last = null;
            for (int i = 0; i < messages.length(); i++) if (messages.getJSONObject(i).optString("chat").equals(chat)) last = messages.getJSONObject(i).getString("id");
            if (last != null) { data.getJSONObject("read_messages").put(chat, last); store.save(data); publishView(); }
        } catch (Exception ignored) { } }); } catch (Exception busy) { }
    }
    /**
     * Reply by voice from the car to an existing contact. The same rules as a typed message, plus: the switch is on,
     * Parano1d mode is off, the wallet is unlocked, the person isn't blocked, the chat rules were accepted and online
     * delivery or nearby is on. The car shows the result in the notification; nothing is sent on any refusal.
     */
    static void carReply(android.content.Context context, String chat, int id, String spoken, Runnable finished) {
        Runnable work = () -> {
            String problem = null; String text = spoken == null ? "" : spoken.trim();
            try {
                if (!VoiceControls.carReplies(context)) problem = "Replying from the car is off in Parano1d › Settings › Voice & car.";
                else if (data == null || !walletUnlockedNow()) problem = "Unlock Parano1d on your phone first. Nothing was sent.";
                else if (data.optBoolean("paranoid_mode")) problem = "Replies from the car are off in Parano1d mode.";
                else if (text.isEmpty()) problem = "Nothing to send.";
                else if (text.length() > 2000) problem = "That message is too long for the car. Nothing was sent.";
                else if (!chatSafety().optBoolean("rules_accepted")) problem = "Open Parano1d and accept the chat rules first.";
                else if (ChatPolicyText.breaksRules(text)) problem = "That message breaks the chat rules. Nothing was sent.";
                else if (blockedSender(chat.substring(2))) problem = "That contact is blocked. Nothing was sent.";
                else if (!data.optBoolean("online_delivery", true)) problem = "Online message delivery is off. Nothing was sent.";
                else {
                    findContact(chat.substring(2)); // must be a saved contact
                    sendMessage(chat, new JSONObject().put("type", "text").put("text", text));
                    flushOutbox(); publishView();
                }
            } catch (Exception failed) { problem = "Couldn't send. Nothing was sent."; }
            try {
                androidx.core.app.Person me = new androidx.core.app.Person.Builder().setName(I18n.t("You")).setKey("me").build();
                androidx.core.app.NotificationCompat.MessagingStyle style = new androidx.core.app.NotificationCompat.MessagingStyle(me)
                    .addMessage(problem == null ? text : problem, System.currentTimeMillis(), problem == null ? null : new androidx.core.app.Person.Builder().setName(I18n.t("Parano1d")).setKey("app").build());
                context.getSystemService(android.app.NotificationManager.class).notify(id, new androidx.core.app.NotificationCompat.Builder(context, "messages")
                    .setSmallIcon(R.drawable.ic_message).setStyle(style).setOnlyAlertOnce(true).setAutoCancel(true).setLocalOnly(true)
                    .setVisibility(androidx.core.app.NotificationCompat.VISIBILITY_PRIVATE).setTimeoutAfter(problem == null ? 15_000 : 60_000).build());
            } catch (Exception ignored) { }
            finished.run();
        };
        try { chatWorker.execute(work); } catch (Exception busy) { finished.run(); }
    }

    private static String checkEndpoint(String endpoint) throws Exception {
        URL url = new URL(endpoint); String host = url.getHost();
        boolean local = host.equals("127.0.0.1") || host.equals("localhost");
        if (!(url.getProtocol().equals("https") || url.getProtocol().equals("http") && local) || url.getUserInfo() != null || url.getRef() != null || url.getQuery() != null) throw new Exception("Use an HTTPS address or loopback HTTP");
        return endpoint.replaceAll("/+$", "");
    }
    private static JSONObject http(String base, String path, JSONObject body, JSONObject auth) throws Exception {
        if (protectedRoute) {
            JSONObject headers = new JSONObject().put("Accept", "application/json");
            if (body != null) headers.put("Content-Type", "application/json");
            if (auth != null) { headers.put("x-paramo1d-time", auth.getString("time_ms")); headers.put("x-paramo1d-signature", auth.getString("signature")); }
            return tunnelCore(new JSONObject().put("op", "request").put("url", checkEndpoint(base) + path).put("method", body == null ? "GET" : "POST").put("body", body == null ? "" : body.toString()).put("headers", headers));
        }
        return httpDirect(base, path, body, auth);
    }
    private static final okhttp3.OkHttpClient directClient = new okhttp3.OkHttpClient.Builder()
        .followRedirects(false).followSslRedirects(false)
        .connectTimeout(8, TimeUnit.SECONDS).readTimeout(12, TimeUnit.SECONDS).callTimeout(20, TimeUnit.SECONDS)
        .dns(host -> {
            java.util.ArrayList<java.net.InetAddress> addresses = new java.util.ArrayList<>();
            try { addresses.addAll(okhttp3.Dns.SYSTEM.lookup(host)); } catch (java.net.UnknownHostException unavailable) { if (!host.equals("chat.parano1d.org")) throw unavailable; }
            if (host.equals("chat.parano1d.org")) { java.net.InetAddress fallback = java.net.InetAddress.getByAddress(new byte[]{(byte)159, (byte)198, 45, 62}); if (!addresses.contains(fallback)) addresses.add(fallback); }
            return addresses;
        }).build();
    private static JSONObject httpDirect(String base, String path, JSONObject body, JSONObject auth) throws Exception {
        okhttp3.Request.Builder request = new okhttp3.Request.Builder().url(checkEndpoint(base) + path).header("Accept", "application/json");
        if (auth != null) request.header("x-paramo1d-time", auth.getString("time_ms")).header("x-paramo1d-signature", auth.getString("signature"));
        if (body != null) {
            byte[] bytes = body.toString().getBytes(StandardCharsets.UTF_8);
            if (bytes.length > 1024 * 1024) throw new Exception("Message exceeds delivery limit");
            request.post(okhttp3.RequestBody.create(bytes, okhttp3.MediaType.get("application/json")));
        }
        okhttp3.OkHttpClient routeClient = directClient;
        if (protectedRoute) {
            android.net.Network physical = physicalNetwork();
            routeClient = directClient.newBuilder().socketFactory(physical.getSocketFactory()).dns(host -> {
                java.util.ArrayList<java.net.InetAddress> addresses = new java.util.ArrayList<>();
                try { addresses.addAll(java.util.Arrays.asList(physical.getAllByName(host))); } catch (java.net.UnknownHostException unavailable) { if (!host.equals("chat.parano1d.org")) throw unavailable; }
                if (host.equals("chat.parano1d.org")) { java.net.InetAddress fallback = java.net.InetAddress.getByAddress(new byte[]{(byte)159,(byte)198,45,62}); if (!addresses.contains(fallback)) addresses.add(fallback); }
                return addresses;
            }).build();
        }
        try (okhttp3.Response response = routeClient.newCall(request.build()).execute()) {
            if (!response.isSuccessful()) throw new Exception("Relay returned " + response.code());
            if (response.body() == null) throw new Exception("Relay returned an empty reply");
            try (InputStream input = response.body().byteStream(); ByteArrayOutputStream output = new ByteArrayOutputStream()) {
                byte[] buffer = new byte[8192]; int count;
                while ((count = input.read(buffer)) >= 0) { if (output.size() + count > 4 * 1024 * 1024) throw new Exception("Delivery reply exceeds limit"); output.write(buffer, 0, count); }
                return new JSONObject(output.toString(StandardCharsets.UTF_8.name()));
            }
        }
    }

    private static android.net.Network physicalNetwork() throws Exception {
        android.net.ConnectivityManager connectivity = application.getSystemService(android.net.ConnectivityManager.class);
        android.net.Network fallback = null;
        for (android.net.Network network : connectivity.getAllNetworks()) {
            android.net.NetworkCapabilities caps = connectivity.getNetworkCapabilities(network);
            if (caps == null || !caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET) || caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_VPN)) continue;
            if (caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) && caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED)) return network;
            if (caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED)) fallback = network;
        }
        if (fallback == null) throw new Exception("Connect to Wi-Fi or mobile data first");
        return fallback;
    }
    private static JSONObject tunnelCore(JSONObject request) throws Exception {
        JSONObject response = new JSONObject(NativeTunnel.call(request.toString()));
        if (!response.optBoolean("ok")) throw new Exception(response.optString("error", "Protected connection unavailable"));
        return response.getJSONObject("result");
    }
    /** Bring-your-own VPN (owner, 6 Dec): true while the person's VPN is down and they allowed going direct, or while the
     *  phone's own VPN already carries everything. The wallet then connects as it does with the setting off. */
    static JSONArray freshRecentSends() throws Exception {
        long now = System.currentTimeMillis(); JSONArray list = data.optJSONArray("recent_sends"), fresh = new JSONArray();
        for (int i = 0; list != null && i < list.length(); i++) { JSONObject e = list.optJSONObject(i); if (e != null && now - e.optLong("at") < 600_000 && e.optLong("at") <= now + 60_000) fresh.put(e); }
        if (list != null && fresh.length() != list.length()) { if (fresh.length() == 0) data.remove("recent_sends"); else data.put("recent_sends", fresh); store.save(data); }
        return fresh;
    }
    static volatile boolean vpnDirect;
    static volatile String vpnNotice; // shown once after a file import
    static boolean routeOn() { JSONObject loaded = data; return loaded != null && loaded.optBoolean("protected_route") && !vpnDirect; }
    private static SecureStore vpnStore;
    /** The imported configuration (holds a private key): its own encrypted file, never in data, view, backups or logs. */
    private static JSONObject userVpn() throws Exception {
        if (vpnStore == null) vpnStore = new SecureStore(application, "vpn.pmc", 64 * 1024);
        JSONObject saved = readSide(vpnStore); return saved.has("private_key") ? saved : null;
    }
    private static void saveUserVpn(JSONObject config) throws Exception {
        if (vpnStore == null) vpnStore = new SecureStore(application, "vpn.pmc", 64 * 1024);
        vpnStore.save(config == null ? new JSONObject() : config);
    }
    static boolean systemVpnActive() {
        try {
            android.net.ConnectivityManager connectivity = application.getSystemService(android.net.ConnectivityManager.class);
            android.net.Network active = connectivity.getActiveNetwork(); if (active == null) return false;
            android.net.NetworkCapabilities caps = connectivity.getNetworkCapabilities(active);
            return caps != null && caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_VPN); // our tunnel is in-app, never an Android VPN
        } catch (Exception unknown) { return false; }
    }
    private static JSONObject myVpnView() throws Exception {
        JSONObject saved = null; try { saved = userVpn(); } catch (Exception unreadable) { }
        return new JSONObject().put("saved", saved != null).put("summary", saved == null ? null : WgConfig.summary(saved))
            .put("block_when_down", data.optBoolean("vpn_block_when_down")).put("system_vpn", systemVpnActive()).put("direct", vpnDirect);
    }
    /** A newly imported configuration replaces the running one. A start that has to wait is retried by poll(). */
    private static void restartUserVpn() {
        try {
            if (data == null || !data.optBoolean("protected_route")) return;
            try { tunnelCore(new JSONObject().put("op", "stop")); } catch (Exception ignored) { }
            protectedRoute = false; tunnelStarting = false; vpnDirect = false;
            tunnelState = new JSONObject().put("enabled", true).put("checking", false).put("connected", false);
            try { beginProtection(); } catch (Exception later) { nextProtectionAttempt = 0; }
        } catch (Exception ignored) { }
    }
    private static void beginProtection() throws Exception {
        if (tunnelStarting) return;
        nextProtectionAttempt = System.currentTimeMillis() + 20000;
        if (data.getJSONObject("chain").optBoolean("running")) throw new Exception("Wait for the current wallet operation");
        requireIdentity();
        final JSONObject user = userVpn();
        if (user == null) throw new Exception("Import your VPN configuration first (Settings › Connections › Use my VPN).");
        data.put("protected_route", true); protectedRoute = true;
        // The phone's own VPN is already up: don't start a second tunnel. The wallet's traffic already goes through it.
        if (systemVpnActive()) {
            vpnDirect = true; core("route_set", new JSONObject());
            tunnelState = new JSONObject().put("enabled", true).put("checking", false).put("connected", false).put("system_vpn", true)
                .put("problem", "VPN active: your phone's own VPN already carries the wallet's traffic, so a second one isn't started.");
            store.save(data); publishView(); return;
        }
        final String token = randomHex(32);
        final android.net.Network network = physicalNetwork();
        javax.net.ssl.TrustManagerFactory trust = javax.net.ssl.TrustManagerFactory.getInstance(javax.net.ssl.TrustManagerFactory.getDefaultAlgorithm());
        trust.init((java.security.KeyStore)null); final JSONArray roots = new JSONArray();
        for (javax.net.ssl.TrustManager manager : trust.getTrustManagers()) if (manager instanceof javax.net.ssl.X509TrustManager) for (java.security.cert.X509Certificate certificate : ((javax.net.ssl.X509TrustManager)manager).getAcceptedIssuers()) roots.put(android.util.Base64.encodeToString(certificate.getEncoded(), android.util.Base64.NO_WRAP));
        final boolean block = data.optBoolean("vpn_block_when_down");
        connectionGeneration++; data.put("connection", new JSONObject().put("online", false)); nextInboxAttempt = 0; store.save(data); directClient.dispatcher().cancelAll();
        if (block || !vpnDirect) { vpnDirect = false; core("route_set", new JSONObject().put("port", 65534).put("token", token)); } // nothing leaves directly while starting
        tunnelStarting = true; tunnelState = new JSONObject().put("enabled", true).put("checking", true);
        deliveryWorker.execute(() -> {
            JSONObject result = null; String problem = null;
            try {
                // The endpoint's name is looked up on the phone's own network, then the tunnel starts with its address.
                String host = user.getString("endpoint_host"); int colon = host.lastIndexOf(':');
                String name = host.substring(0, colon).replace("[", "").replace("]", ""), port = host.substring(colon + 1);
                java.net.InetAddress address = network.getAllByName(name)[0];
                String endpoint = (address instanceof java.net.Inet6Address ? "[" + address.getHostAddress().replaceAll("%.*$", "") + "]" : address.getHostAddress()) + ":" + port;
                JSONObject config = new JSONObject(user.toString()).put("endpoint", endpoint); config.remove("endpoint_host");
                result = tunnelCore(new JSONObject().put("op", "start_user").put("user", config)
                    .put("config", new JSONObject().put("token", token).put("network_handle", network.getNetworkHandle()).put("root_certificates", roots)));
                tunnelCore(new JSONObject().put("op", "request").put("url", "https://chat.parano1d.org/healthz").put("method", "GET"));
                result = tunnelCore(new JSONObject().put("op", "status"));
                if (!protectedRoute) throw new InterruptedException("Connection cancelled");
                nativeResult(new JSONObject().put("op", "route_set").put("port", result.getInt("proxy_port")).put("token", token));
            } catch (Exception error) { problem = error.getMessage() == null ? "unavailable" : error.getMessage(); } // never logged: it can name the person's server
            final JSONObject checked = result; final String failure = problem;
            chatWorker.execute(() -> { try {
                tunnelStarting = false;
                if (!protectedRoute) { core("route_set", new JSONObject()); tunnelCore(new JSONObject().put("op", "stop")); tunnelState = new JSONObject().put("enabled", false); vpnDirect = false; publishView(); return; }
                protectionFailures = failure == null ? 0 : protectionFailures + 1; nextProtectionAttempt = System.currentTimeMillis() + Math.min(60000, 10000L * (1 + protectionFailures));
                tunnelState = new JSONObject().put("enabled", true).put("checking", false).put("connected", failure == null);
                if (failure == null) { vpnDirect = false; if (checked != null) tunnelState.put("transport", checked.optString("transport")); nextNodeAttempt = 0; }
                else if (data.optBoolean("vpn_block_when_down")) {
                    vpnDirect = false; // stays on the dead route: nothing goes out directly
                    tunnelState.put("blocked", true).put("problem", failure.contains("EPERM") || failure.contains("Binding socket") ? "Another VPN app blocks this one. Exclude Parano1d in its per-app settings, or turn this one off." : "Your VPN is down. Wallet traffic is blocked until it reconnects (you chose this). Retrying.");
                } else {
                    // Said plainly, never silent: the wallet goes direct until the person's VPN is back.
                    vpnDirect = true; core("route_set", new JSONObject()); try { tunnelCore(new JSONObject().put("op", "stop")); } catch (Exception ignored) { }
                    tunnelState.put("direct", true).put("problem", "Your VPN is down. Wallet traffic is going directly, without your VPN, until it reconnects. Retrying.");
                    connectionGeneration++; nextNodeAttempt = 0;
                }
                publishView(); poll();
            } catch (Exception ignored) { } });
        });
    }

    private void paranoidModeHaptic() {
        runOnUiThread(() -> {
            if (android.provider.Settings.System.getInt(getContentResolver(), android.provider.Settings.System.HAPTIC_FEEDBACK_ENABLED, 1) == 0) return;
            try {
                android.os.Vibrator vibrator;
                if (android.os.Build.VERSION.SDK_INT >= 31) {
                    android.os.VibratorManager manager = getSystemService(android.os.VibratorManager.class);
                    vibrator = manager == null ? null : manager.getDefaultVibrator();
                } else vibrator = getSystemService(android.os.Vibrator.class);
                if (vibrator == null || !vibrator.hasVibrator()) return;
                android.os.VibrationEffect effect = android.os.VibrationEffect.createOneShot(40, android.os.VibrationEffect.DEFAULT_AMPLITUDE);
                if (android.os.Build.VERSION.SDK_INT >= 33) {
                    vibrator.vibrate(effect, new android.os.VibrationAttributes.Builder().setUsage(android.os.VibrationAttributes.USAGE_TOUCH).build());
                } else {
                    vibrator.vibrate(effect, new android.media.AudioAttributes.Builder().setUsage(android.media.AudioAttributes.USAGE_ASSISTANCE_SONIFICATION).build());
                }
            } catch (RuntimeException unavailable) {
                web.performHapticFeedback(android.view.HapticFeedbackConstants.CONTEXT_CLICK);
            }
        });
    }

    private void walletScreenAwake(boolean awake) {
        runOnUiThread(() -> {
            if (isDestroyed()) return;
            if (awake) getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            else getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        });
    }
    private void startChainAction(String id, JSONObject request) throws Exception {
        startChainAction(id,request,false);
    }
    private void startChainAction(String id, JSONObject request, boolean automatic) throws Exception {
        if (watchMode()) { if (!request.getString("op").equals("sync")) throw new Exception("This is a watch-only address, so it can't send or sign. Add its master key to use it fully."); }
        else requireIdentity();
        if (giftChecking) throw new Exception("Wait for the gift card check to finish, then try again.");
        if (data.getJSONObject("chain").optBoolean("running")) {
            if (!automatic && request.getString("op").equals("sync") && data.getJSONObject("chain").optBoolean("automatic")) {
                if (pendingRefresh!=null || pendingChain!=null) throw new Exception("Wait for the current wallet operation");
                if (nativeResult(new JSONObject().put("op","node_status")).optBoolean("renewing_authorization")) { reply(id,success(view()));return; }
                pendingRefresh=new PendingChain(this,id,new JSONObject(request.toString()));
                walletScreenAwake(true);
                android.util.Log.i("Paramo1dWallet","Balance refresh joined the active check");
                return;
            }
            if (!automatic && data.getJSONObject("chain").optBoolean("automatic") && pendingChain==null) { pendingChain=new PendingChain(this,id,new JSONObject(request.toString()));nextNodeAttempt=System.currentTimeMillis()+10000;return; }
            throw new Exception("Wait for the current wallet operation");
        }
        boolean fromWatch = request.optBoolean("watch"); request.remove("watch");
        boolean watchReady = fromWatch && !getSystemService(android.app.KeyguardManager.class).isDeviceLocked();
        if (!nodeAllowed() && !request.getString("op").equals("payment_send") && !watchReady) throw new Exception("Open Parano1d to update your wallet");
        if (nodeAllowed() && !offline()) nodeControl(true);
        if (!automatic) nextNodeAttempt=System.currentTimeMillis()+10000;
        if (request.getString("op").equals("payment_send")) reserveStorage(2 * 1024 * 1024);
        if(automatic) request.put("follow",true);
        JSONObject snapshot = new JSONObject().put("seed_hex",watchMode()?data.getString("watch_key"):WalletAccounts.activeSeed(data)).put("account_index", watchMode() ? 0 : WalletAccounts.activeIndex(data)).put("owner",watchMode()?data.getString("watch_address"):ownerAddress()).put("settings",new JSONObject(data.getJSONObject("settings").toString())).put("paranoid_mode",data.optBoolean("paranoid_mode"));
        snapshot.put("wallet_via_nodes", privacyAllows("wallet_via_nodes"));
        snapshot.put("online",data.getJSONObject("connection").optBoolean("online"));
        if (watchMode()) snapshot.put("owner_address", data.getString("watch_address"));
        if (request.getString("op").equals("payment_preview")) snapshot.put("prepared_payments",new JSONArray(data.getJSONArray("prepared_payments").toString())).put("receipts",new JSONArray(data.getJSONArray("receipts").toString()));
        if (request.getString("op").equals("payment_send")) snapshot.put("pending_review",new JSONObject(data.getJSONObject("pending_review").toString()));
        if (request.has("gift_from") && request.has("gift_key")) {
            snapshot.put("seed_hex", request.getString("gift_key")).put("account_index", 0).put("owner", request.getString("gift_from")); snapshot.remove("owner_address");
            if (snapshot.has("prepared_payments")) snapshot.put("prepared_payments", new JSONArray()).put("receipts", new JSONArray());
            request.remove("gift_key");
        }
        if (request.getString("op").startsWith("asset_send_") || request.getString("op").equals("asset_reconcile")) {
            snapshot.put("profile", new JSONObject(data.getJSONObject("profile").toString()).put("address", ownerAddress())).put("backup_saved_ms", data.optLong("backup_saved_ms"));
            if (data.has("observations")) snapshot.put("observations", new JSONArray(data.getJSONArray("observations").toString()));
        }
        if (request.getString("op").equals("broadcast_preview") || request.getString("op").equals("broadcast_send")) {
            JSONObject found = null; JSONArray messages = data.getJSONArray("messages");
            for (int i = 0; i < messages.length(); i++) if (messages.getJSONObject(i).getString("id").equals(request.getString("message_id"))) found = messages.getJSONObject(i);
            if (found == null || !found.getJSONObject("message").getString("type").equals("transaction")) throw new Exception("Payment packet is unavailable");
            request.put("intent_hex", found.getJSONObject("message").getString("intent_hex"));
        }
        data.getJSONObject("chain").put("running", true).put("automatic",automatic);
        activeChainOperation=request.getString("op");
        final long generation = ++chainGeneration;
        chainStartedElapsed = android.os.SystemClock.elapsedRealtime(); chainDeadlineMs = chainDeadline(activeChainOperation); chainReplyId = id; chainOwner = this;
        try {
        publishView();
        if (!automatic) walletScreenAwake(true);
        chainWorker.execute(() -> {
            final long operationStarted=android.os.SystemClock.elapsedRealtime();
            if (!automatic && request.optString("op").equals("sync")) android.util.Log.i("Paramo1dWallet","Balance refresh started");
            try {
                final JSONObject completed = chainAction(request, snapshot);
                SpeedHealth.record(application, request.optString("op"), android.os.SystemClock.elapsedRealtime() - operationStarted, true, null);
                postChainResult(() -> {
                    if (generation != chainGeneration) { android.util.Log.w("Paramo1dWallet", "Ignored a late result from a stopped step"); return; }
                    Exception completionError = null;
                    try {
                        if(snapshot.optBoolean("paranoid_mode")!=data.optBoolean("paranoid_mode")) {
                            nextNodeAttempt=0; data.getJSONObject("chain").put("retrying",false);
                            reply(id,success(view())); return;
                        }
                        JSONObject result = completed;
                        if(request.optString("op").equals("sync")) {
                            connectionAdvisor.walletConnected();
                            if(snapshot.optBoolean("paranoid_mode")&&!result.getJSONObject("chain").optBoolean("deferred"))logWalletMetrics("Completed P2P check");
                        }
                        if (request.optString("op").equals("sync") && (!automatic || pendingRefresh!=null || !result.getJSONObject("chain").optBoolean("deferred"))) android.util.Log.i("Paramo1dWallet","Balance refresh finished in "+(android.os.SystemClock.elapsedRealtime()-operationStarted)+" ms: "+(result.getJSONObject("chain").optBoolean("deferred")?"unchanged":"verified"));
                        if(result.optJSONObject("chain")!=null && result.getJSONObject("chain").optBoolean("deferred")) {
                            data.getJSONObject("chain").put("retrying",false).put("watched_at_ms",System.currentTimeMillis()).put("watch_ms",android.os.SystemClock.elapsedRealtime()-operationStarted).put("running",false).put("automatic",false);
                            data.getJSONObject("chain").remove("mode_pending");
                            data.getJSONObject("chain").put("transport",data.optBoolean("paranoid_mode")?"direct-p2p":"rpc");
                            nextNodeAttempt=System.currentTimeMillis()+10000;
                            reply(id, success(view()));
                            return;
                        }
                        JSONObject oldChain=data.getJSONObject("chain");
                        boolean changed=!request.getString("op").equals("sync") || oldChain.optLong("height")!=result.getJSONObject("chain").optLong("height") || !oldChain.optString("block_hash").equals(result.getJSONObject("chain").optString("block_hash"));
                        data.getJSONObject("chain").put("running", false);
        if ((data.optBoolean("background_delivery") || data.optBoolean("protected_route")) && !DeliveryService.isRunning()) {
            try { application.startForegroundService(new Intent(application, DeliveryService.class)); } catch (RuntimeException requiresForeground) { }
        }
        if (data.optBoolean("protected_route") && !protectedRoute) beginProtection();
                        String op = request.getString("op");
                        if (op.equals("sync")) data.put("chain", result.getJSONObject("chain").put("running", false).put("automatic",false).put("checked_at_ms", System.currentTimeMillis()));
                        // Mesh refresh: the verified chain point and balance from the update; the next online check replaces it.
                        if (op.equals("mesh_install")) data.put("chain", result.getJSONObject("chain").put("running", false).put("automatic",false).put("checked_at_ms", System.currentTimeMillis()));
                        if (op.equals("sync")) try { JSONObject verified = data.getJSONObject("chain"); WalletAlerts.observeBalance(application, ownerAddress(), alertWalletName(), verified.optString("balance"), verified.optLong("balance_height", verified.optLong("height")), visible); } catch (Exception ignored) { }
                        if (op.equals("sync")) crossCheckIfDue();
                        if (op.equals("sync")) checkOtherWallets();
                        if (op.equals("sync")) saveBackgroundWatch();
                        if (op.equals("payment_preview")) {
                            if (request.has("gift_from")) result.put("gift_from", request.getString("gift_from")).put("gift_claim", true);
                            JSONObject wallet=request.has("gift_from") ? null : result.optJSONObject("wallet"),current=data.getJSONObject("chain");
                            if(wallet!=null && wallet.optLong("balance_height")>=current.optLong("balance_height")) {
                                wallet.put("running",false).put("automatic",false).put("observed_height",current.optLong("observed_height")).put("checked_at_ms",result.optBoolean("using_saved_state")?current.optLong("checked_at_ms"):System.currentTimeMillis());
                                data.put("chain",wallet);
                            }
                            data.put("pending_review", result);
                            JSONObject publicReview = new JSONObject(result.toString()); publicReview.remove("unsigned_intent"); result = publicReview;
                        }
                        if (op.equals("payment_send")) {
                            if (request.has("gift_from")) { result.put("gift_claim", true).put("gift_from", request.getString("gift_from")); clearGiftView(); }
                            // The sending wallet (iOS 221): Home's Pending counts only the shown wallet's own unsettled sends.
                            if (!request.has("gift_from")) result.put("from", snapshot.optString("owner"));
                            data.remove("pending_review"); data.getJSONArray("prepared_payments").put(result);
                            if (!result.optString("replaces_txid").isEmpty()) {
                                JSONArray packets = data.getJSONArray("prepared_payments");
                                for (int i = 0; i < packets.length(); i++) {
                                    JSONObject previous = packets.getJSONObject(i);
                                    if (previous.optString("txid").equals(result.getString("replaces_txid")) && epochRejection(previous.optString("delivery_error"))) previous.put("replaced_by", result.getString("txid"));
                                }
                            }
                            store.save(data);
                            String destination = result.optString("chat");
                            if (destination.startsWith("d:")) try { sendMessage(destination, new JSONObject().put("type", "transaction").put("intent_hex", result.getString("intent_hex"))); } catch (Exception deferredChat) { result.put("chat_delivery_error", deferredChat.getMessage()); }
                            watch(result.getString("txid"), destination.startsWith("d:") ? destination : "wallet");
                            if (!request.has("gift_from")) { rememberAlertDetails(result.getString("txid"), "noid", result.optString("amount"), result.optString("fee"), result.optString("to")); WalletAlerts.sent(application, "noid", result.optString("amount"), result.optString("fee"), result.optString("to"), result.getString("txid"), visible); }
                            store.save(data); queueOwnBroadcast(result);
                            flushOutbox(); result = new JSONObject().put("state", view()).put("txid", result.getString("txid")).put("submitted", false).put("delivery_queued", !offline() && (data.optBoolean("paranoid_mode") || !data.getJSONObject("settings").optString("rpc").isEmpty()))
                                .put("offline_saved", offline()).put("send_by_ms", sentByMs(result.getString("txid")));
                        }
                        if (op.equals("asset_send_approve") && result.has("lock")) rememberStake(result, request);
                        if ((op.equals("asset_send_approve") || op.equals("asset_send_retry")) && result.optBoolean("submitted")) {
                            watch(result.getString("txid"), "wallet");
                            if (op.equals("asset_send_approve")) {
                                String shown = request.optString("display_kind");
                                String kind = "nft".equals(shown) ? "nft" : "stake".equals(shown) && result.has("lock") ? "stake" : "token", fee = request.optString("display_fee").replace(" NOID", "").trim();
                                String to = "stake".equals(kind) ? "" : request.optString("confirmed_to"); // a stake stays at this wallet
                                rememberAlertDetails(result.getString("txid"), kind, request.optString("display_amount"), fee, to);
                                WalletAlerts.sent(application, kind, request.optString("display_amount"), fee, to, result.getString("txid"), visible);
                            }
                        }
                        if (op.equals("asset_sync")) WatchBridge.nftUpdate(application);
                        if (op.equals("receipt_verify")) { JSONObject receipt = result.getJSONObject("receipt"); boolean exists = false; JSONArray receipts = data.getJSONArray("receipts"); for (int i = 0; i < receipts.length(); i++) if (receipts.getJSONObject(i).getString("txid").equals(receipt.getString("txid"))) { JSONObject previous = receipts.getJSONObject(i); for (String key : new String[]{"message_id","invoice_id"}) if (receipt.optString(key).isEmpty()) receipt.put(key,previous.optString(key)); receipts.put(i,receipt); exists = true; break; } if (!exists) receipts.put(receipt); result.put("state", view()); }
                        if (op.equals("broadcast_send")) { String destination = "g:parano1d"; JSONArray messages = data.getJSONArray("messages"); for (int i = 0; i < messages.length(); i++) if (messages.getJSONObject(i).getString("id").equals(request.getString("message_id"))) { destination = messages.getJSONObject(i).getString("chat"); messages.getJSONObject(i).remove("broadcast_error"); } // 14 Dec (as iOS): payment status updates go only to the person paid, never to the public room.
                            if (destination.startsWith("d:")) { watch(result.getString("txid"), destination); sendMessage(destination, new JSONObject().put("type", "relay_update").put("txid", result.getString("txid")).put("stage", "submitted").put("receipt_hex", JSONObject.NULL)); }
                            else watch(result.getString("txid"), "wallet");
                            flushOutbox(); }
                        data.getJSONObject("chain").put("retrying",false); quietFailures=0;
                        if (!automatic || changed) store.save(data);
                        if (automatic) nextNodeAttempt=System.currentTimeMillis()+3000;
                        publishView(); reply(id, success(op.equals("sync") ? view() : result));
                    } catch (Exception error) { completionError=error;if(automatic)nextNodeAttempt=System.currentTimeMillis()+15000;reply(id, failure(error)); }
                    finally { finishChainAction(completionError); }
                });
            } catch (Exception error) { SpeedHealth.record(application, request.optString("op"), android.os.SystemClock.elapsedRealtime() - operationStarted, false, error.getMessage()); postChainResult(() -> { if (generation != chainGeneration) return; boolean modeChanged=snapshot.optBoolean("paranoid_mode")!=data.optBoolean("paranoid_mode"),routeChanged=restartingWalletRoute; try { if(modeChanged||routeChanged) {nextNodeAttempt=0;data.getJSONObject("chain").put("retrying",false);reply(id,success(view()));return;} if (request.optString("op").equals("sync") && (!automatic || pendingRefresh!=null)) android.util.Log.i("Paramo1dWallet","Balance refresh failed after "+(android.os.SystemClock.elapsedRealtime()-operationStarted)+" ms: "+(String.valueOf(error.getMessage()).startsWith("Peers cannot supply")?error.getMessage():error.getClass().getSimpleName()));recordBroadcastFailure(request, error); if(request.optString("op").equals("sync")&&transportFailure(error)) connectionAdvisor.walletFailed(System.currentTimeMillis()); if(automatic){
                // iOS 37/38 #16: a check that failed right after a Wi-Fi ↔ cellular switch, or a first failure, retries
                // quietly and soon; only a repeated failure shows "Needs attention".
                boolean afterSwitch=System.currentTimeMillis()-networkChangedAt<30_000L; quietFailures=afterSwitch?quietFailures:quietFailures+1;
                boolean quiet=afterSwitch||quietFailures<=1;
                nextNodeAttempt=System.currentTimeMillis()+(quiet?3000:15000);data.getJSONObject("chain").put("retrying",!quiet&&nodeAllowed());} reply(id, failure(error)); } catch(Exception ignored){} finally {finishChainAction(modeChanged||routeChanged?null:error);} }); }
        });
        } catch (Exception error) {
            finishChainAction(error);
            throw error;
        }
    }
    /** True when the last verified check is over 2 minutes old (or the clock looks wrong): then routine chain checks run
     *  even while a payment screen is open, so a pause can never become indefinite (iOS 221, wallet safety gate rule 3). */
    static boolean verifiedBlockOld() {
        try { return ChainPolicy.verifiedBlockOld(data.getJSONObject("chain").optLong("checked_at_ms"), System.currentTimeMillis()); } catch (Exception e) { return true; }
    }
    /** Runs on the state worker every few seconds: a chain step past its deadline is stopped and the node worker replaced.
     *  Its late result, if it ever comes, is ignored: nothing new is signed or accepted from a stopped step. */
    private static void stopOverdueChainStep() {
        try {
            if (data == null || !data.getJSONObject("chain").optBoolean("running") || chainDeadlineMs <= 0) return;
            if (android.os.SystemClock.elapsedRealtime() - chainStartedElapsed < chainDeadlineMs) return;
            String op = activeChainOperation; MainActivity owner = chainOwner; String id = chainReplyId;
            chainGeneration++; chainDeadlineMs = 0;
            ExecutorService stuck = chainWorker; chainWorker = newChainWorker(); stuck.shutdownNow();
            android.util.Log.w("Paramo1dWallet", "Stopped a chain step past its deadline: " + op);
            Exception late = new Exception(op.equals("sync") ? "The network didn't answer in time. Your balance is shown as last verified; the check will run again."
                : "The network didn't answer in time. Nothing new was signed or accepted. Try again.");
            nextNodeAttempt = System.currentTimeMillis() + 10_000;
            if (owner != null) { if (id != null) owner.reply(id, owner.failure(late)); owner.finishChainAction(late); }
            else data.getJSONObject("chain").put("running", false).put("automatic", false);
        } catch (Exception ignored) { }
    }
    /** What an alert says about a send (kept for the "confirmed" alert): never a key; the address is shortened when shown. */
    /**
     * 14 Dec (as iOS 98/295): a stake's own history card (Home → History): what was locked, at which block, until which
     * block, and which site asked. Saved with the wallet that signed it; the newest 200 are kept.
     */
    private static void rememberStake(JSONObject result, JSONObject request) {
        try {
            JSONObject lock = result.getJSONObject("lock");
            JSONArray stakes = data.optJSONArray("stakes"); if (stakes == null) { stakes = new JSONArray(); data.put("stakes", stakes); }
            for (int i = 0; i < stakes.length(); i++) if (result.getString("txid").equals(stakes.getJSONObject(i).optString("txid"))) return;
            String site = request.optString("site_host");
            stakes.put(new JSONObject().put("txid", result.getString("txid")).put("asset_id", lock.getString("asset_id")).put("units", lock.getString("units"))
                .put("unlock_height", lock.getLong("unlock_height")).put("locked_height", result.optLong("locked_height")).put("at_ms", System.currentTimeMillis())
                .put("owner", ownerAddress()).put("fee", request.optString("display_fee").replace(" NOID", "").trim())
                .put("site", site.matches("[A-Za-z0-9.-]{1,253}") ? site : ""));
            while (stakes.length() > 200) stakes.remove(0);
            store.save(data);
        } catch (Exception ignored) { }
    }
    private static void rememberAlertDetails(String txid, String kind, String what, String fee, String to) {
        try {
            JSONObject all = data.optJSONObject("alert_details"); if (all == null) { all = new JSONObject(); data.put("alert_details", all); }
            all.put(txid, new JSONObject().put("kind", kind).put("what", clip(what, 80)).put("fee", clip(fee, 30)).put("to", WalletKeys.validAddress(to) ? to : "").put("ms", System.currentTimeMillis()));
            if (all.length() > 60) { String oldest = null; long at = Long.MAX_VALUE; for (java.util.Iterator<String> k = all.keys(); k.hasNext(); ) { String t = k.next(); long ms = all.getJSONObject(t).optLong("ms"); if (ms < at) { at = ms; oldest = t; } } if (oldest != null) all.remove(oldest); }
        } catch (Exception ignored) { }
    }
    private static JSONObject alertDetails(String txid) {
        try {
            JSONObject saved = data.optJSONObject("alert_details"); if (saved != null && saved.has(txid)) return saved.getJSONObject(txid);
            JSONArray packets = data.getJSONArray("prepared_payments");
            for (int i = 0; i < packets.length(); i++) { JSONObject p = packets.getJSONObject(i); if (txid.equals(p.optString("txid"))) return new JSONObject().put("kind", "noid").put("what", p.optString("amount")).put("fee", p.optString("fee")).put("to", p.optString("to")); }
        } catch (Exception ignored) { }
        return new JSONObject();
    }
    private static String alertWalletName() {
        try { JSONObject wallet = WalletAccounts.active(data); String name = wallet != null ? wallet.optString("name") : data.optString("wallet_name"); return name == null ? "" : name; } catch (Exception e) { return ""; }
    }
    private static void postChainResult(Runnable result) {
        // A completed wallet operation must reach the state worker even when
        // the bounded queue is temporarily full. Only the wallet worker waits.
        try { chatWorker.execute(result); }
        catch (java.util.concurrent.RejectedExecutionException full) {
            try { ((ThreadPoolExecutor)chatWorker).getQueue().put(result); }
            catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
        }
    }
    private void finishChainAction(Exception error) {
        boolean routeChanged=restartingWalletRoute;restartingWalletRoute=false;activeChainOperation="";
        if (pauseAfterChain) { pauseAfterChain = false; if (!visible) nodeControl(false); }
        if(routeChanged) nextNodeAttempt=0;
        PendingChain refresh=pendingRefresh; pendingRefresh=null;
        PendingChain pending=pendingChain; pendingChain=null;
        walletScreenAwake(false);
        try {
            data.getJSONObject("chain").put("running",false).put("automatic",false);
            if(pendingProtection) {
                pendingProtection=false;
                if(data.optBoolean("protected_route")) {
                    try { beginProtection(); }
                    catch(Exception unavailable) {tunnelState=new JSONObject().put("enabled",true).put("checking",false).put("connected",false).put("problem","Protected connection could not start. Open Connections to retry.");}
                }
            }
            publishView();
            if(refresh!=null) refresh.owner.reply(refresh.id,error==null?refresh.owner.success(view()):refresh.owner.failure(error));
        } catch(Exception completionError) {
            if(refresh!=null) refresh.owner.reply(refresh.id,refresh.owner.failure(error==null?completionError:error));
        } finally {
            if(refresh!=null) refresh.owner.walletScreenAwake(false);
            if(pending!=null) {try{pending.owner.startChainAction(pending.id,pending.request,false);}catch(Exception nextError){pending.owner.reply(pending.id,pending.owner.failure(nextError));}}
        }
    }
    private JSONObject chainAction(JSONObject request, JSONObject snapshot) throws Exception {
        String op = request.getString("op");
        String rpc = snapshot.getJSONObject("settings").optString("rpc");
        boolean paranoid=snapshot.optBoolean("paranoid_mode");
        // Private (iOS 68): wallet data and sends through blockchain peers only, like Parano1d mode, without its other limits.
        boolean viaPeers = paranoid || !snapshot.optBoolean("wallet_via_nodes", true);
        request.put("paranoid_mode",viaPeers);
        File artifacts = new File(getFilesDir(), "artifacts"); File chain = new File(getFilesDir(), "chain");
        if (op.equals("broadcast_send") && !viaPeers && rpc.isEmpty()) throw new Exception("Add a chain data endpoint in Settings");
        if (op.equals("mesh_install")) {
            // Requester: the node engine verifies the courier's chain with the same verifier as a peer download and
            // installs it only if every check passes; then this wallet's offline view is rebuilt from the carried coin
            // proofs, checked again against that locally verified chain. No network is used.
            File courier = new File(request.getString("courier_path"));
            try {
                if (paranoid) throw new Exception("Refresh through a nearby phone is off in Parano1d mode.");
                if (!courier.getCanonicalPath().startsWith(new File(getCacheDir(), "mesh").getCanonicalPath() + File.separator)) throw new Exception("Invalid chain update");
                installParameters(artifacts);
                if (!new File(artifacts, "legacy").isFile()) throw new Exception("Install the released verification parameters first.");
                String owner = snapshot.getString("owner");
                JSONObject imported = AssetSend.node(new JSONObject().put("op", "mesh_import").put("owner", owner).put("courier_path", courier.getAbsolutePath())
                    .put("artifacts", artifacts.getAbsolutePath()).put("data_dir", chain.getAbsolutePath()));
                File saved = new File(chain, "wallet-" + owner + ".json");
                JSONObject coins = new JSONObject(new String(java.nio.file.Files.readAllBytes(saved.toPath()), java.nio.charset.StandardCharsets.UTF_8));
                if (!owner.equals(coins.optString("owner")) || coins.optJSONArray("proofs") == null) throw new Exception("The update's coin proofs couldn't be read.");
                JSONObject args = new JSONObject().put("op", "wallet_sync").put("artifacts", artifacts.getAbsolutePath()).put("data_dir", chain.getAbsolutePath()).put("rpc", "")
                    .put("seed_hex", snapshot.getString("seed_hex")).put("account_index", snapshot.optInt("account_index")).put("mesh_proofs", coins.getJSONArray("proofs"));
                JSONObject synced = nativeResult(args).put("transport", "mesh-courier");
                meshRefresh().installed(imported.optLong("height"));
                return new JSONObject().put("chain", synced);
            } catch (Exception refused) { meshRefresh().refused(refused.getMessage()); throw refused; }
            finally { courier.delete(); }
        }
        if (op.equals("mesh_export")) {
            // Helper: a newer verified chain point and the requester's coin proofs (looked up through Parano1d World
            // nodes, which learn that one address). Public data only; no key is used.
            JSONObject asked = request.getJSONObject("mesh_request"); String id = asked.optString("request_id").toLowerCase(java.util.Locale.ROOT);
            File out = new File(new File(getCacheDir(), "mesh"), "outgoing-" + id + ".bin");
            try {
                if (paranoid) throw new Exception("Helping is off in Parano1d mode.");
                MeshRefresh.parseRequest(ColdQR.canonical(asked).getBytes(java.nio.charset.StandardCharsets.UTF_8), System.currentTimeMillis());
                installParameters(artifacts);
                if (!new File(artifacts, "legacy").isFile()) throw new Exception("Install the released verification parameters first.");
                if (!out.getParentFile().isDirectory() && !out.getParentFile().mkdirs()) throw new Exception("No room for the update.");
                AssetSend.node(new JSONObject().put("op", "mesh_export").put("owner", asked.getString("owner")).put("have_height", asked.getLong("have_height"))
                    .put("have_hash", asked.getString("have_hash")).put("origin_key", asked.optString("origin_key")).put("out_path", out.getAbsolutePath())
                    .put("artifacts", artifacts.getAbsolutePath()).put("data_dir", chain.getAbsolutePath()));
                byte[] body = java.nio.file.Files.readAllBytes(out.toPath());
                meshRefresh().send(id, body);
                return new JSONObject().put("mesh_helped", true);
            } catch (Exception failed) { meshRefresh().exportFailed(id, failed.getMessage()); throw failed; }
            finally { out.delete(); }
        }
        if (op.equals("sync") || op.equals("payment_preview")) {
            installParameters(artifacts);
            if (!new File(artifacts, "legacy").isFile()) throw new Exception("Install the released verification parameters to synchronize");
            if (op.equals("payment_preview") && !viaPeers && rpc.isEmpty() && !request.optBoolean("use_cached")) throw new Exception("Add a chain data endpoint in Settings");
            JSONObject args = new JSONObject(request.toString()).put("artifacts", artifacts.getAbsolutePath()).put("data_dir", chain.getAbsolutePath()).put("rpc", rpc).put("seed_hex", snapshot.getString("seed_hex")).put("account_index", snapshot.optInt("account_index"));
            if (snapshot.has("owner_address")) { if (op.equals("payment_preview")) throw new Exception("Watch-only addresses can't send."); args.put("owner_address", snapshot.getString("owner_address")); }
            if (op.equals("payment_preview")) {
                args.put("online",snapshot.optBoolean("online"));
                // Like iOS 165: skip coins/slots that peers' pending transactions already claim, and stop
                // before signing if the relay floor is above the fixed fee. Best effort; planning works without it.
                if (!request.optBoolean("use_cached") && snapshot.optBoolean("online")) {
                    try { JSONObject pool = nativeResult(new JSONObject().put("op", "peer_mempool").put("artifacts", artifacts.getAbsolutePath())); if (pool.optInt("peers") > 0) args.put("mempool", pool); } catch (Exception ignored) { }
                }
                JSONArray reservations = new JSONArray(), prepared = snapshot.getJSONArray("prepared_payments"), receipts = snapshot.getJSONArray("receipts");
                for (int i = 0; i < prepared.length(); i++) {
                    JSONObject packet = prepared.getJSONObject(i);
                    if (!packet.has("reservation")) continue;
                    JSONObject reservation = new JSONObject(packet.getJSONObject("reservation").toString());
                    for (int j = 0; j < receipts.length(); j++) { JSONObject receipt = receipts.getJSONObject(j); if (receipt.optBoolean("verified") && receipt.optString("txid").equals(packet.getString("txid"))) reservation.put("included_height", receipt.getLong("height")); }
                    reservations.put(reservation);
                }
                args.put("reservations", reservations);
                // Offline mode: the saved verified data only, never an endpoint or a peer.
                JSONObject planned = offline() ? nativeResult(args.put("online", false).put("use_cached", true)) : withEndpoints(snapshot.getJSONObject("settings"), args);
                return planned.put("chat", request.optString("chat")).put("invoice_id", request.optString("invoice_id")).put("replaces_txid", request.optString("replaces_txid"));
            }
            if (viaPeers || !rpc.isEmpty()) return new JSONObject().put("chain", withEndpoints(snapshot.getJSONObject("settings"), args.put("op", "wallet_sync")));
            JSONObject synced = nativeResult(args.put("op", "sync_once")); return new JSONObject().put("chain", synced.getJSONObject("verified"));
        }
        // Token and NFT sends through the iOS Node + wallet cores (see AssetSend). Same rules as iOS: verified
        // parent, canonical review, fresh approval, journal reservation until verified settlement or expiry.
        if (op.equals("asset_send_prepare") || op.equals("asset_send_approve") || op.equals("asset_send_retry") || op.equals("asset_reconcile")) {
            installParameters(artifacts);
            if (!new File(artifacts, "legacy").isFile()) throw new Exception("Install the released verification parameters to synchronize");
            File files = getFilesDir();
            // Runs on the chain worker: reads only the snapshot; the reply step registers status watches.
            if (op.equals("asset_send_prepare")) return AssetSend.prepare(snapshot, artifacts, chain, files, request);
            if (op.equals("asset_send_approve")) return AssetSend.approve(snapshot, artifacts, chain, files, request, viaPeers);
            if (op.equals("asset_send_retry")) return AssetSend.retry(snapshot, artifacts, files, request.getString("txid"), viaPeers).put("txid", request.getString("txid")).put("submitted", true);
            return AssetSend.reconcile(snapshot, artifacts, chain, files);
        }
        if (op.equals("asset_sync")) {
            installParameters(artifacts);
            if (!new File(artifacts, "legacy").isFile()) throw new Exception("Install the released verification parameters to synchronize");
            // Like the iOS device node: verify the chain from peers and install/catch up the Native State that holds tokens and NFTs.
            return new JSONObject().put("assets", nativeResult(new JSONObject().put("op", "sync_once").put("artifacts", artifacts.getAbsolutePath()).put("data_dir", chain.getAbsolutePath())));
        }
        if (op.equals("payment_send")) {
            JSONObject review = snapshot.getJSONObject("pending_review");
            if (!review.getString("review_id").equals(request.getString("review_id"))) throw new Exception("Payment review has changed");
            // iOS 55/251: a payment signed from a saved chain check must still have time to reach the network inside the
            // chain's current 144-block period. With under 10 minutes left nothing is signed.
            // The verified block's own time; without it, when this phone verified it (as iOS does).
            long checkedAt = data != null && data.getJSONObject("chain").optLong("height") == review.optLong("height") ? data.getJSONObject("chain").optLong("checked_at_ms") : 0;
            long timeLeft = ChainPolicy.paymentTimeLeftMs(review.optLong("height"), review.optLong("block_time", checkedAt), review.optLong("valid_through_height"), System.currentTimeMillis());
            boolean online = data != null && data.optJSONObject("connection") != null && data.getJSONObject("connection").optBoolean("online");
            boolean savedCheck = review.optBoolean("using_saved_state") || !online;
            if (savedCheck && !ChainPolicy.offlineSignAllowed(timeLeft))
                throw new Exception("This phone's last chain check is too old for an offline payment: it would run out of time before it could confirm. Nothing was signed. Connect to the internet for a moment so the wallet can update, or refresh through a nearby phone, then send again.");
            JSONObject authorized = nativeResult(WalletKeys.approval(new JSONObject().put("op", "payment_authorize"), request).put("paranoid_mode",viaPeers).put("seed_hex", snapshot.getString("seed_hex")).put("account_index", snapshot.optInt("account_index")).put("review_id", review.getString("review_id")).put("unsigned_intent", review.getString("unsigned_intent")).put("data_dir", chain.getAbsolutePath()).put("artifacts", artifacts.getAbsolutePath()).put("online", snapshot.optBoolean("online")).put("gift_view", request.optBoolean("gift_view")));
            authorized.put("chat", review.optString("chat")).put("invoice_id", review.optString("invoice_id")).put("replaces_txid", review.optString("replaces_txid"));
            if (review.has("valid_through_height")) authorized.put("valid_through_height", review.getLong("valid_through_height"));
            for (String key : new String[]{"to", "amount", "fee"}) authorized.put(key, review.get(key));
            authorized.put("submitted", false).put("created_ms", System.currentTimeMillis());
            if (timeLeft != Long.MAX_VALUE) authorized.put("send_by_ms", System.currentTimeMillis() + timeLeft);
            return authorized;
        }
        if (op.equals("receipt_verify")) {
            installParameters(artifacts);
            JSONObject args = new JSONObject(request.toString()).put("op", "receipt_check").put("artifacts", artifacts.getAbsolutePath()).put("data_dir", chain.getAbsolutePath());
            JSONObject accepted = new JSONObject(new String(java.nio.file.Files.readAllBytes(new File(chain, "accepted.json").toPath()), StandardCharsets.UTF_8));
            args.put("bundle", new File(chain, accepted.getString("bundle")).getAbsolutePath());
            JSONObject receipt = nativeResult(args).put("message_id", request.optString("message_id")).put("invoice_id", request.optString("invoice_id")).put("receipt_hex", request.getString("receipt_hex"));
            return new JSONObject().put("receipt", receipt);
        }
        JSONObject args = new JSONObject(request.toString()).put("rpc", rpc).put("seed_hex", snapshot.getString("seed_hex")).put("account_index", snapshot.optInt("account_index"));
        return withEndpoints(snapshot.getJSONObject("settings"), args);
    }

    private void installParameters(File directory) throws Exception {
        if (!directory.isDirectory() && !directory.mkdirs()) throw new Exception("Cannot prepare verification storage");
        String[] files = getAssets().list("parameters");
        if (files == null || files.length == 0) throw new Exception("Build the APK with the released verification parameters");
        String release;
        try (java.io.BufferedReader input = new java.io.BufferedReader(new java.io.InputStreamReader(getAssets().open("parameters/release.id"), StandardCharsets.UTF_8))) { release = input.readLine(); }
        if (release == null || !release.matches("[0-9a-f]{64}")) throw new Exception("Invalid verification release identity");
        File marker = new File(directory, ".release"); boolean complete = marker.isFile() && release.equals(new String(java.nio.file.Files.readAllBytes(marker.toPath()), StandardCharsets.UTF_8));
        for (String name : files) complete &= new File(directory, name).isFile();
        if (complete) return;
        for (String name : files) {
            if (!name.matches("[a-z0-9.-]{1,64}")) throw new Exception("Invalid verification parameter name");
            File target = new File(directory, name);
            android.util.AtomicFile file = new android.util.AtomicFile(target); java.io.FileOutputStream output = null;
            try (InputStream input = getAssets().open("parameters/" + name)) {
                output = file.startWrite(); byte[] buffer = new byte[65536]; int count;
                while ((count = input.read(buffer)) != -1) output.write(buffer, 0, count);
                file.finishWrite(output);
            } catch (Exception error) { if (output != null) file.failWrite(output); throw error; }
        }
        android.util.AtomicFile record = new android.util.AtomicFile(marker); java.io.FileOutputStream output = record.startWrite();
        try { output.write(release.getBytes(StandardCharsets.UTF_8)); record.finishWrite(output); } catch (Exception error) { record.failWrite(output); throw error; }
    }

    @Override protected void onActivityResult(int request, int result, Intent intent) {
        super.onActivityResult(request, result, intent);
        if (appLock.activityResult(request, result)) return;
        if (request == COLD_SCAN_REQUEST) {
            String scanId = pendingScanId; pendingScanId = null; pendingScanKind = null;
            boolean permitted = unlockedSystemFlows.remove(request);
            if (permitted) appLock.opened();
            if (scanId == null) return;
            String body = result == RESULT_OK && intent != null ? intent.getStringExtra(ColdScanActivity.BODY) : null;
            chatWorker.execute(() -> { try { deliverScan(body == null || !permitted ? new JSONObject().put("scan_id", scanId).put("cancelled", true) : new JSONObject().put("scan_id", scanId).put("cold_body", body)); } catch (Exception ignored) { } });
            return;
        }
        if (request == QR_SCAN_REQUEST) {
            String scanId = pendingScanId, kind = pendingScanKind;
            pendingScanId = null; pendingScanKind = null;
            boolean permitted = unlockedSystemFlows.remove(request);
            if (permitted) appLock.opened();
            if (scanId == null) return;
            String contents = com.journeyapps.barcodescanner.ScanIntentResult.parseActivityResult(result, intent).getContents();
            chatWorker.execute(() -> {
                try {
                    JSONObject response;
                    if (contents == null || !permitted) response = new JSONObject().put("cancelled", true);
                    else if ("gift".equals(kind)) {
                        // A gift card link, or a paper wallet's plain or password-protected key. Only the text goes back to
                        // the Claim screen, which checks it again; nothing is saved.
                        String text = contents.trim();
                        boolean ok = text.length() <= 1500 && (text.matches("https://(www\\.)?parano1dworld\\.com/?#Claim\\?[A-Za-z0-9_=&%.~-]+")
                            || text.matches("https://(www\\.)?parano1dworld\\.com/gift/[a-z]{3,12}/?#[A-Za-z0-9_=&%.~-]+") || text.matches("paramo1d://claim/?\\?[A-Za-z0-9_=&%.~-]+")
                            || text.replaceAll("[\\s-]", "").matches("[0-9a-fA-F]{64}") || text.replaceAll("\\s", "").matches("p1wenc1\\.[A-Za-z0-9_-]{22}\\.[A-Za-z0-9_-]{16}\\.[A-Za-z0-9_-]{64}"));
                        response = ok ? new JSONObject().put("kind", "gift").put("text", text) : new JSONObject().put("error", "That isn't a gift card or paper wallet QR.");
                    }
                    else if ("vpn".equals(kind)) {
                        // A VPN provider's WireGuard QR: imported here, so its private key never reaches the app's screens.
                        JSONObject config = WgConfig.parse(contents); saveUserVpn(config);
                        response = new JSONObject().put("kind", "vpn").put("imported", true);
                        restartUserVpn();
                        publishView();
                    }
                    else if ("walletlink".equals(kind)) {
                        // Wallet Link (internal edition): only a real p1wc1 link goes back; the page then asks the relay for the site.
                        response = WALLET_LINK && WalletLink.parse(contents) != null ? new JSONObject().put("kind", "walletlink").put("text", contents.trim())
                            : new JSONObject().put("error", "That isn't a Wallet Link code. Use the code on the website's Connect wallet screen.");
                    }
                    else if ("move".equals(kind)) {
                        // Device move: only a P1WMV1 offer or hello goes back; the move screen checks it again.
                        String text = contents.trim();
                        response = text.startsWith("P1WMV1:") && text.length() <= 300 ? new JSONObject().put("kind", "move").put("text", text) : new JSONObject().put("error", "That isn't a Parano1d wallet code. Use the code on your other device's Move or sync devices screen.");
                    }
                    else if ("mining".equals(kind)) {
                        String code = Mining.parseCode(contents);
                        response = code == null ? new JSONObject().put("error", "That isn't a Parano1d World mining pairing QR. Use the one on your mining computer's dashboard.") : new JSONObject().put("kind", "mining").put("text", code);
                    } else if ("address".equals(kind) && PaymentLinks.parse(contents) != null) {
                        // A pay-link QR or a website checkout link: address, amount and label only; the review still applies.
                        JSONObject link = PaymentLinks.parse(contents);
                        response = new JSONObject().put("kind", "address").put("text", link.getString("to")).put("amount", link.optString("amount")).put("label", link.optString("label"));
                    } else response = nativeResult(new JSONObject().put("op", "qr_parse").put("kind", kind).put("text", contents));
                    deliverScan(response.put("scan_id", scanId));
                } catch (Exception error) { try { deliverScan(new JSONObject().put("scan_id", scanId).put("error", error.getMessage())); } catch (Exception ignored) {} }
            });
            return;
        }
        if (unlockedSystemFlows.remove(request)) appLock.opened();
        if ((request == 40 || request == 41 || request == 42 || request == 45 || request == 46) && backupPickerActive) { backupPickerActive = false; appLock.opened(); }
        if (request == 45) {
            final byte[] file = pendingMoveFile; pendingMoveFile = null;
            final android.net.Uri target = result == RESULT_OK && intent != null ? intent.getData() : null;
            if (file != null && target != null) chatWorker.execute(() -> {
                try (OutputStream output = getContentResolver().openOutputStream(target)) { if (output == null) throw new Exception("Cannot write"); output.write(file); runOnUiThread(() -> android.widget.Toast.makeText(this, I18n.t("Backup file saved. Keep its passphrase separately."), android.widget.Toast.LENGTH_LONG).show()); }
                catch (Exception failed) { runOnUiThread(() -> android.widget.Toast.makeText(this, I18n.t("The backup file could not be saved. Try again."), android.widget.Toast.LENGTH_LONG).show()); }
                finally { java.util.Arrays.fill(file, (byte) 0); }
            });
            else if (file != null) java.util.Arrays.fill(file, (byte) 0);
        }
        if (request == 46 && result == RESULT_OK && intent != null && intent.getData() != null) {
            final android.net.Uri picked = intent.getData();
            chatWorker.execute(() -> {
                try (InputStream input = getContentResolver().openInputStream(picked); ByteArrayOutputStream output = new ByteArrayOutputStream()) {
                    if (input == null) throw new Exception("That file couldn't be read.");
                    byte[] buffer = new byte[65536]; int count;
                    while ((count = input.read(buffer)) != -1) { if (output.size() + count > DeviceMove.MAX_STREAM + 4096) throw new Exception("That file is too large to be a Parano1d backup file."); output.write(buffer, 0, count); }
                    move.fileChosen(output.toByteArray());
                } catch (Exception failed) { try { move.cancel(); } catch (Exception ignored) { } runOnUiThread(() -> android.widget.Toast.makeText(this, I18n.t(failed.getMessage() == null ? "That file couldn't be read." : failed.getMessage()), android.widget.Toast.LENGTH_LONG).show()); }
            });
        }
        if (request == 42 && result == RESULT_OK && intent != null && intent.getData() != null) {
            final android.net.Uri picked = intent.getData();
            chatWorker.execute(() -> {
                String notice;
                try (java.io.InputStream input = getContentResolver().openInputStream(picked)) {
                    byte[] bytes = new byte[16 * 1024 + 1]; int total = 0, n;
                    while (total < bytes.length && (n = input.read(bytes, total, bytes.length - total)) > 0) total += n;
                    if (total > 16 * 1024) throw new WgConfig.Invalid("That file is too large to be a VPN configuration.");
                    JSONObject config = WgConfig.parse(new String(bytes, 0, total, StandardCharsets.UTF_8)); java.util.Arrays.fill(bytes, (byte) 0);
                    saveUserVpn(config);
                    restartUserVpn();
                    notice = "VPN configuration imported.";
                } catch (WgConfig.Invalid invalid) { notice = invalid.getMessage(); }
                catch (Exception unreadable) { notice = "That file couldn't be read."; }
                vpnNotice = notice; try { publishView(); } catch (Exception ignored) { }
            });
        }
        if (request == 40 && result == RESULT_OK && intent != null && pendingBackup != null) {
            String backup = pendingBackup; pendingBackup = null;
            chatWorker.execute(() -> { try {
                try (OutputStream output = getContentResolver().openOutputStream(intent.getData())) { if (output == null) throw new Exception("Cannot write backup"); output.write(backup.getBytes(StandardCharsets.UTF_8)); }
                data.put("backup_saved_ms", System.currentTimeMillis()); store.save(data); publishView();
                runOnUiThread(() -> android.widget.Toast.makeText(this, I18n.t("Backup saved. Keep its password separately."), android.widget.Toast.LENGTH_LONG).show());
            } catch (Exception ignored) { runOnUiThread(() -> android.widget.Toast.makeText(this, I18n.t("Backup could not be saved. Please try again."), android.widget.Toast.LENGTH_LONG).show()); } });
        } else if (request == 40) pendingBackup = null;
        if (request == 41 && result == RESULT_OK && intent != null && pendingRestorePassword != null) {
            String password = pendingRestorePassword; pendingRestorePassword = null;
            chatWorker.execute(() -> { try (InputStream input = getContentResolver().openInputStream(intent.getData()); ByteArrayOutputStream output = new ByteArrayOutputStream()) {
                if (input == null) throw new Exception("Cannot read backup"); byte[] buffer = new byte[8192]; int count;
                while ((count = input.read(buffer)) != -1) { if (output.size() + count > 65 * 1024 * 1024) throw new Exception("Backup exceeds size limit"); output.write(buffer, 0, count); }
                handle(new JSONObject().put("op", "backup_restore").put("password", password).put("backup", output.toString(StandardCharsets.UTF_8.name())));
                runOnUiThread(() -> { if (!isDestroyed()) web.reload(); });
            } catch (Exception error) { runOnUiThread(() -> android.widget.Toast.makeText(this, I18n.t(error.getMessage()), android.widget.Toast.LENGTH_LONG).show()); } });
        } else if (request == 41) pendingRestorePassword = null;
        if (request == 62 && result == RESULT_OK) startNearby();
        if (request == 63) NearbyService.scan();
    }
    private void startNearby() {
        try {
            String[] required = android.os.Build.VERSION.SDK_INT >= 31 ? new String[]{"android.permission.BLUETOOTH_SCAN", "android.permission.BLUETOOTH_CONNECT", "android.permission.BLUETOOTH_ADVERTISE"} : new String[]{"android.permission.ACCESS_FINE_LOCATION"};
            java.util.ArrayList<String> missing = new java.util.ArrayList<>(); for (String permission : required) if (checkSelfPermission(permission) != android.content.pm.PackageManager.PERMISSION_GRANTED) missing.add(permission);
            if (android.os.Build.VERSION.SDK_INT >= 33 && !notificationPermissionAsked && checkSelfPermission("android.permission.POST_NOTIFICATIONS") != android.content.pm.PackageManager.PERMISSION_GRANTED) { notificationPermissionAsked = true; missing.add("android.permission.POST_NOTIFICATIONS"); }
            if (!missing.isEmpty()) { requestPermissions(missing.toArray(new String[0]), 61); return; }
            android.bluetooth.BluetoothAdapter adapter = getSystemService(android.bluetooth.BluetoothManager.class).getAdapter();
            if (adapter == null) throw new Exception("Bluetooth is unavailable on this device");
            if (!adapter.isEnabled()) { startActivityForResult(new Intent(android.bluetooth.BluetoothAdapter.ACTION_REQUEST_ENABLE), 62); return; }
            startForegroundService(new Intent(this, NearbyService.class));
            startActivityForResult(new Intent(android.bluetooth.BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE).putExtra(android.bluetooth.BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION, 120), 63);
        } catch (Exception error) { android.widget.Toast.makeText(this, I18n.t(error.getMessage()), android.widget.Toast.LENGTH_LONG).show(); }
    }
    @Override public void onRequestPermissionsResult(int request, String[] permissions, int[] grants) {
        super.onRequestPermissionsResult(request, permissions, grants);
        if (request == 60 || request == 61 || request == 64) appLock.opened();
        if (request == 64) { java.util.concurrent.CountDownLatch waiting = notificationAnswer; if (waiting != null) waiting.countDown(); return; }
        if (request == 60) { chatWorker.execute(() -> { try { if (data != null) publishView(); } catch (Exception ignored) {} }); return; }
        if (request != 61) return;
        boolean allowed = true;
        for (int i = 0; i < permissions.length; i++) if (!permissions[i].equals("android.permission.POST_NOTIFICATIONS") && grants[i] != android.content.pm.PackageManager.PERMISSION_GRANTED) allowed = false;
        if (allowed) {
            startNearby(); // permissions are granted now; startNearby checks them again before touching Bluetooth
        } else android.widget.Toast.makeText(this, I18n.t("Nearby needs permission to connect to nearby devices. Internet chat remains available."), android.widget.Toast.LENGTH_LONG).show();
    }
    private static void watch(String txid, String chat) throws Exception {
        JSONArray old = data.getJSONArray("watches"), watches = new JSONArray(); long now = System.currentTimeMillis();
        for (int i = 0; i < old.length(); i++) { JSONObject item = old.getJSONObject(i); if (now - item.optLong("created_ms", now) < 3600000 && !item.optString("stage").equals("included")) watches.put(item); }
        data.put("watches", watches);
        for (int i = 0; i < watches.length(); i++) if (watches.getJSONObject(i).getString("txid").equals(txid) && watches.getJSONObject(i).getString("chat").equals(chat)) return;
        if (watches.length() < 20) watches.put(new JSONObject().put("txid", txid).put("chat", chat).put("created_ms", now).put("last_ms", 0).put("stage", "submitted"));
    }
    private static boolean epochRejection(String error) {
        return error.contains("BadEpochAnchor") || error.startsWith("Payment epoch changed.");
    }
    private static void recordBroadcastFailure(JSONObject request, Exception error) throws Exception {
        if (!request.optString("op").equals("broadcast_send") || !epochRejection(String.valueOf(error.getMessage()))) return;
        JSONArray messages = data.getJSONArray("messages");
        for (int i = 0; i < messages.length(); i++) {
            JSONObject message = messages.getJSONObject(i);
            if (message.optString("id").equals(request.optString("message_id"))) message.put("broadcast_error", String.valueOf(error.getMessage()).substring(0, Math.min(300, String.valueOf(error.getMessage()).length())));
        }
        store.save(data);
    }
    private static long sentByMs(String txid) throws Exception {
        JSONArray packets = data.getJSONArray("prepared_payments");
        for (int i = 0; i < packets.length(); i++) if (packets.getJSONObject(i).optString("txid").equals(txid)) return packets.getJSONObject(i).optLong("send_by_ms");
        return 0;
    }
    private static void queueOwnBroadcast(JSONObject packet) throws Exception {
        if (offline()) return; // saved; sent first thing when the phone is back online (iOS 55/251)
        String rpc = data.getJSONObject("settings").optString("rpc"); boolean paranoid=data.optBoolean("paranoid_mode"); if (!paranoid && rpc.isEmpty() || paranoid && !visible) return;
        String txid = packet.getString("txid"); if (!sendingPayments.add(txid)) return;
        packet.put("last_delivery_ms", System.currentTimeMillis());
        final JSONObject frozen = new JSONObject(packet.toString());
        final JSONObject endpoints = new JSONObject(data.getJSONObject("settings").toString());
        try { paymentDeliveryWorker.execute(() -> {
            String failure = null; final long sendStarted = android.os.SystemClock.elapsedRealtime();
            try { withEndpoints(endpoints, new JSONObject(frozen.toString()).put("op", "broadcast_send").put("rpc", rpc).put("paranoid_mode",paranoid).put("artifacts",new File(application.getFilesDir(),"artifacts").getAbsolutePath()).put("data_dir",new File(application.getFilesDir(),"chain").getAbsolutePath())); }
            catch (Exception error) { failure = error.getMessage(); }
            SpeedHealth.record(application, "broadcast_send", android.os.SystemClock.elapsedRealtime() - sendStarted, failure == null, failure);
            final String error = failure;
            chatWorker.execute(() -> { try {
                JSONArray packets = data.getJSONArray("prepared_payments");
                // A resend of a payment that already reached the network never turns it back into "not sent", and
                // never posts a second "submitted" update to the chat.
                final boolean already = frozen.optBoolean("submitted");
                for (int i = 0; i < packets.length(); i++) if (packets.getJSONObject(i).getString("txid").equals(frozen.getString("txid"))) { JSONObject q = packets.getJSONObject(i); if (error == null) { q.put("submitted", true); q.remove("delivery_error"); } else if (!already && !q.optBoolean("submitted")) q.put("submitted", false).put("delivery_error", error.substring(0, Math.min(300, error.length()))); }
                JSONArray tapIn = data.optJSONArray("tap_received");
                for (int i = 0; tapIn != null && i < tapIn.length(); i++) if (tapIn.getJSONObject(i).optString("txid").equals(frozen.getString("txid"))) {
                    JSONObject entry = tapIn.getJSONObject(i);
                    if (TapFollow.finished(entry)) continue;
                    // iOS 69: sent once it reaches the network; a real refusal fails it and the person is always told.
                    if (error == null) { if (TapFollow.WAITING.equals(TapFollow.status(entry))) TapFollow.mark(entry, TapFollow.SENT, System.currentTimeMillis(), "Sent to the network · not confirmed yet"); }
                    else if (TapFollow.refusal(error)) { TapFollow.mark(entry, TapFollow.FAILED, System.currentTimeMillis(), TapFollow.FAILED_NOTE); WalletAlerts.tapFailed(application, entry.optString("amount_micronoid"), entry.optString("txid")); }
                }
                if (error == null && !already) { JSONObject message = new JSONObject().put("type", "relay_update").put("txid", frozen.getString("txid")).put("stage", "submitted").put("receipt_hex", JSONObject.NULL); if (frozen.optString("chat").startsWith("d:")) sendMessage(frozen.getString("chat"), message); else recordObservation(new JSONObject().put("id", randomHex(32)).put("sender", data.getJSONObject("profile")).put("chat", "wallet").put("created_ms", System.currentTimeMillis()).put("message", message)); }
                store.save(data); flushOutbox(); publishView();
            } catch (Exception ignored) { } finally { sendingPayments.remove(txid); } });
        }); } catch (java.util.concurrent.RejectedExecutionException busy) { sendingPayments.remove(txid); }
    }
    /** iOS 69 tap to pay follow-through: each received tap payment goes waiting → sent → confirmed, or failed (always
     *  told), with the same signed bytes resent once if the network lost it. Finished entries stay listed 3 days. */
    private static void followTapPayments(boolean reconnected, long now) throws Exception {
        JSONArray tapReceived = data.optJSONArray("tap_received");
        if (tapReceived == null || tapReceived.length() == 0) return;
        Set<String> included = new HashSet<>(); JSONArray watching = data.getJSONArray("watches");
        for (int j = 0; j < watching.length(); j++) if ("included".equals(watching.getJSONObject(j).optString("stage"))) included.add(watching.getJSONObject(j).optString("txid"));
        long verifiedHeight = data.getJSONObject("chain").optLong("height");
        boolean online = !offline() && data.optJSONObject("connection") != null && data.getJSONObject("connection").optBoolean("online");
        boolean changed = false; JSONArray keep = new JSONArray();
        for (int i = 0; i < tapReceived.length(); i++) {
            JSONObject entry = tapReceived.getJSONObject(i);
            String txid = entry.optString("txid");
            // Owner 20:31 CT: online, a waiting tap payment gets 1 minute to reach the network (the clock starts when online).
            if (online && TapFollow.WAITING.equals(TapFollow.status(entry)) && !entry.has("online_ms")) { entry.put("online_ms", now); changed = true; }
            String action = TapFollow.next(entry, now, included.contains(txid), verifiedHeight, sendingPayments.contains(txid));
            if (action.equals("remove")) { changed = true; continue; }
            keep.put(entry);
            if (action.equals("confirm")) {
                TapFollow.mark(entry, TapFollow.CONFIRMED, now, "Confirmed on the network"); changed = true;
                WalletAlerts.tapConfirmed(application, entry.optString("amount_micronoid"), txid, visible);
            } else if (action.equals("confirm_late")) {
                entry.remove("timed_out"); TapFollow.mark(entry, TapFollow.CONFIRMED, now, TapFollow.LATE_NOTE); changed = true;
                WalletAlerts.tapConfirmedLate(application, entry.optString("amount_micronoid"), txid);
            } else if (action.equals("fail")) {
                TapFollow.mark(entry, TapFollow.FAILED, now, TapFollow.FAILED_NOTE); entry.put("timed_out", true); changed = true;
                WalletAlerts.tapFailed(application, entry.optString("amount_micronoid"), txid);
            } else if (action.equals("broadcast")) {
                if (reconnected || now - entry.optLong("last_delivery_ms") >= ChainPolicy.RESEND_UNSENT_MS) queueOwnBroadcast(entry);
            } else if (action.equals("resend") && !sendingPayments.contains(txid)) {
                entry.put("resent", true); changed = true; queueOwnBroadcast(entry);
            }
        }
        if (changed) { data.put("tap_received", keep); store.save(data); publishView(); }
    }
    private static void retryPendingPayments(boolean reconnected) throws Exception {
        if (!data.getJSONObject("connection").optBoolean("online") || tunnelStarting) return;
        long now = System.currentTimeMillis();
        followTapPayments(reconnected, now);
        JSONArray packets = data.getJSONArray("prepared_payments"), receipts = data.getJSONArray("receipts");
        // iOS 234: any approved payment with no receipt is sent again with its identical signed bytes: after 60 s if it
        // never reached the network, every 5 minutes if it did, until a receipt is found or its window has closed.
        long verifiedHeight = data.getJSONObject("chain").optLong("height");
        boolean pendingHere = false;
        Set<String> included = new HashSet<>(); JSONArray watching = data.getJSONArray("watches");
        for (int j = 0; j < watching.length(); j++) if ("included".equals(watching.getJSONObject(j).optString("stage"))) included.add(watching.getJSONObject(j).optString("txid"));
        for (int i = 0; i < packets.length(); i++) { JSONObject packet = packets.getJSONObject(i);
            if (packet.has("replaced_by") || epochRejection(packet.optString("delivery_error")) || now - packet.optLong("created_ms",now) >= 6 * 3600_000L) continue;
            boolean checked = false; for (int j = 0; j < receipts.length(); j++) if (receipts.getJSONObject(j).optBoolean("verified") && receipts.getJSONObject(j).optString("txid").equals(packet.getString("txid"))) { checked = true; break; }
            if (checked || included.contains(packet.getString("txid")) || packet.has("indexed_height") || packet.optString("outcome").equals("spent") || packet.optString("outcome").equals("unspent")) continue;
            long valid = packet.optLong("valid_through_height");
            if (valid == 0 || verifiedHeight <= valid) pendingHere = true;
            if (sendingPayments.contains(packet.getString("txid")) || !ChainPolicy.resendDue(packet.optBoolean("submitted"), packet.optLong("last_delivery_ms"), now, reconnected, verifiedHeight, valid)) continue;
            queueOwnBroadcast(packet); break;
        }
        // iOS 236: while a payment from this phone is pending, its late confirmation isn't an outside spend.
        if (pendingHere) WalletAlerts.noteLocalSend(application);
    }
    private static void recordObservation(JSONObject observation) throws Exception {
        JSONArray old = data.getJSONArray("observations"), next = new JSONArray();
        String sender = observation.getJSONObject("sender").getString("id"); String txid = observation.getJSONObject("message").getString("txid");
        for (int i = 0; i < old.length(); i++) { JSONObject previous = old.getJSONObject(i); boolean same = previous.getJSONObject("sender").getString("id").equals(sender) && previous.getJSONObject("message").getString("txid").equals(txid);
            if (same && previous.getLong("created_ms") > observation.getLong("created_ms")) return;
            if (!same) next.put(previous);
        }
        if (next.length() < 2000) next.put(observation); data.put("observations", next);
    }
    private static void scheduleObservations() throws Exception {
        String rpc = data.getJSONObject("settings").optString("rpc"); boolean paranoid=data.optBoolean("paranoid_mode"); if (!paranoid && rpc.isEmpty() || paranoid && !visible) return;
        final JSONObject observeSettings = new JSONObject(data.getJSONObject("settings").toString());
        JSONArray watches = data.getJSONArray("watches"); long now = System.currentTimeMillis();
        if (receiptWorkPaused()) return; // iOS 235: Review and signing go first; checks resume within 5 minutes at most
        // iOS 233: a payment is due as soon as a newer verified block arrives, not only on its timer.
        long verifiedHeight = data.getJSONObject("chain").optLong("height");
        boolean newBlock = verifiedHeight > lastReceiptBlock; lastReceiptBlock = Math.max(lastReceiptBlock, verifiedHeight);
        for (int i = 0; i < watches.length(); i++) {
            JSONObject watched = watches.getJSONObject(i);
            if(!publicChatEnabled && watched.optString("chat").startsWith("g:"))continue;
            // iOS 229: every 30 s while the payment is under 25 minutes old (nodes keep recent blocks for a limited
            // time), then after 1, 3, 10 and 30 minutes, then every 30 minutes for two days. Never holds up the node.
            long age = now - watched.optLong("created_ms", now), wait = ChainPolicy.receiptCheckWaitMs(age, watched.optInt("late_checks"));
            if (!ChainPolicy.receiptDue(watched.optLong("last_ms"), wait, now, newBlock && age < 2 * 3600_000L) || watched.optString("stage").equals("included") || age >= 48 * 3600_000L) continue;
            if (age >= ChainPolicy.RECENT_RECEIPT_MS) watched.put("late_checks", watched.optInt("late_checks") + 1);
            watched.put("last_ms", now); String txid = watched.getString("txid"); String destination = watched.getString("chat");
            chainWorker.execute(() -> { final long began = android.os.SystemClock.elapsedRealtime();
                try { JSONObject status = withEndpoints(observeSettings, new JSONObject().put("op", "transaction_status").put("rpc", rpc).put("paranoid_mode",paranoid).put("artifacts",new File(application.getFilesDir(),"artifacts").getAbsolutePath()).put("data_dir",new File(application.getFilesDir(),"chain").getAbsolutePath()).put("txid", txid));
                    chatWorker.execute(() -> { try {
                        String stage = status.getString("stage"); if (!(stage.equals("included") || stage.equals("in_mempool"))) return;
                        boolean changed = !watched.getString("stage").equals(stage); if (!changed && System.currentTimeMillis() - watched.optLong("published_ms") < 120000) return;
                        watched.put("stage", stage).put("published_ms", System.currentTimeMillis());
                        if (changed && stage.equals("included")) { JSONObject d = alertDetails(txid); WalletAlerts.finalizedSend(application, d.optString("kind", "noid"), d.optString("what"), d.optString("fee"), d.optString("to"), txid, visible); }
                        JSONObject message = new JSONObject().put("type", "relay_update").put("txid", txid).put("stage", stage).put("receipt_hex", status.opt("receipt_hex"));
                        if (!destination.startsWith("d:")) recordObservation(new JSONObject().put("id", randomHex(32)).put("sender", data.getJSONObject("profile")).put("chat", "wallet").put("created_ms", System.currentTimeMillis()).put("message", message)); else sendMessage(destination, message);
                        flushOutbox(); store.save(data);
                    } catch (Exception ignored) {} });
                    SpeedHealth.record(application, "transaction_status", android.os.SystemClock.elapsedRealtime() - began, true, status.optString("stage"));
                } catch (Exception failed) { SpeedHealth.record(application, "transaction_status", android.os.SystemClock.elapsedRealtime() - began, false, failed.getMessage()); }
            });
            break;
        }
    }
    static void initializeDelivery(android.content.Context context) {
        application = context.getApplicationContext();
        chatWorker.execute(() -> { try {
            if (store == null) store = new SecureStore(application);
            if (data == null) { data = store.read(); initializeFields(); }
            if (!data.has("seed_hex") || !(data.optBoolean("background_delivery",true) || data.optBoolean("protected_route"))) application.stopService(new Intent(application,DeliveryService.class));
        } catch (Exception ignored) { } });
    }
    static void deliveryPoll() {
        chatWorker.execute(() -> { try { if (data != null && data.has("seed_hex")) { poll(); publishView(); } } catch (Exception ignored) { } });
    }
    static void stopDelivery() {
        chatWorker.execute(() -> { try {
            if (data == null) return;
            data.put("background_delivery", false).put("protected_route", false); store.save(data);
            if (protectedRoute) { connectionGeneration++; data.put("connection", new JSONObject().put("online", false)); nextInboxAttempt = 0; }
            // Stop the tunnel only if one was started: turning Background messages off with My VPN never on must not load
            // the tunnel library at all (on the x86_64 emulator that load crashed the app with SIGILL).
            boolean tunnelUsed = protectedRoute || tunnelStarting || (tunnelState != null && tunnelState.optBoolean("enabled"));
            protectedRoute = false; core("route_set", new JSONObject());
            if (tunnelUsed) tunnelCore(new JSONObject().put("op", "stop"));
            tunnelState = new JSONObject().put("enabled", false); publishView();
        } catch (Exception ignored) { } });
    }
    private static void publishView() throws Exception {
        final JSONObject updated = view(); MainActivity activity = active.get();
        WatchBridge.publish(application);
        HomeWidgets.balance(application, data);
        if (activity != null && activity.appLock != null && activity.appLock.needsUnlock()) return;
        if (WALLET_LINK && WalletLinkHub.host != null) WalletLinkHub.resumeAll(); // after unlock: website links answer again (idle ones are dropped)
        if (pendingRefresh!=null && updated.optJSONObject("node").optBoolean("renewing_authorization") && updated.optJSONObject("chain").optBoolean("automatic")) {
            PendingChain refresh=pendingRefresh;pendingRefresh=null;refresh.owner.walletScreenAwake(false);refresh.owner.reply(refresh.id,refresh.owner.success(updated));
        }
        final boolean checking = updated.optJSONObject("chain").optBoolean("running") && (!updated.optJSONObject("chain").optBoolean("automatic") || pendingRefresh!=null);
        final String script = "window.paramo1dUpdate(" + updated.toString() + ")";
        if (activity != null) activity.runOnUiThread(() -> { if (!activity.isDestroyed()) {
            if (checking) activity.getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            else activity.getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            activity.web.evaluateJavascript(script, null);
        } });
    }
    /** R3: the Nearby carry queue is fair (16 per sender, others at most 96 of 128); your own packets always fit. Newest first. */
    private static void retainEnvelope(JSONObject envelope) throws Exception {
        JSONArray history = data.getJSONArray("envelopes"); java.util.List<JSONObject> queue = new java.util.ArrayList<>();
        for (int i = 0; i < history.length(); i++) queue.add(history.getJSONObject(i));
        java.util.List<JSONObject> next = ChatInbox.fairAdd(queue, envelope, ChatInbox.ownId(data), 4L * 1024 * 1024, System.currentTimeMillis());
        if (next == null) return; // the queue is entirely your own packets
        JSONArray out = new JSONArray(); for (int i = next.size() - 1; i >= 0; i--) out.put(next.get(i));
        data.put("envelopes", out);
    }
    /** Other people's packets waiting to go online, with the same fair rules. Never refuses a packet. */
    private static void relayEnvelope(JSONObject envelope) throws Exception {
        JSONArray outbox = data.getJSONArray("outbox"); java.util.List<JSONObject> queue = new java.util.ArrayList<>();
        for (int i = 0; i < outbox.length(); i++) queue.add(outbox.getJSONObject(i));
        java.util.List<JSONObject> next = ChatInbox.fairAdd(queue, envelope, ChatInbox.ownId(data), 4L * 1024 * 1024, Long.MIN_VALUE);
        if (next != null) data.put("outbox", new JSONArray(next));
    }
    static boolean allowsNearbyEnvelope(JSONObject envelope) {return ChatPolicy.allows(envelope,!publicChatEnabled);}
    static java.util.concurrent.CompletableFuture<JSONObject> nearbyCall(String action, JSONObject args) {
        java.util.concurrent.CompletableFuture<JSONObject> future = new java.util.concurrent.CompletableFuture<>();
        try { chatWorker.execute(() -> { try {
            requireIdentity(); JSONObject result = new JSONObject();
            if (action.equals("hello")) result.put("invite", data.getString("invite")).put("contact", data.getJSONObject("profile"));
            else if (action.equals("sign")) result = core("read_auth", args);
            else if (action.equals("verify")) result = core("verify_link", args);
            else if (action.equals("encrypt")) result = core("link_encrypt", args);
            else if (action.equals("decrypt")) result = core("link_decrypt", args);
            else if (action.equals("contact")) result = core("contact_import", args);
            else if (action.equals("connected")) { addContact(args.getJSONObject("contact")); publishView(); }
            else if (action.equals("inventory")) {
                JSONArray ids = new JSONArray(); Set<String> known = new HashSet<>(); long now = System.currentTimeMillis();
                for (String key : new String[]{"outbox", "envelopes"}) { JSONArray list = data.getJSONArray(key); for (int i = 0; i < list.length() && ids.length() < 128; i++) { JSONObject envelope = list.getJSONObject(i); if(!allowsNearbyEnvelope(envelope))continue; String id = envelope.getString("id"); if (envelope.getJSONObject("data").getLong("expires_ms") > now && known.add(id)) ids.put(id); } }
                result.put("ids", ids);
            } else if (action.equals("missing")) {
                JSONArray wanted = new JSONArray(), requested = args.getJSONArray("ids"); if (requested.length() > 128) throw new Exception("Nearby inventory exceeds limit"); Set<String> known = new HashSet<>();
                known.addAll(ChatHistory.clearedIds(data, System.currentTimeMillis()));
                for (String key : new String[]{"envelopes", "messages", "observations"}) { JSONArray list = data.getJSONArray(key); for (int i = 0; i < list.length(); i++) known.add(list.getJSONObject(i).getString("id")); }
                JSONArray waiting = requests().getJSONArray("messages"); for (int i = 0; i < waiting.length(); i++) known.add(waiting.getJSONObject(i).getString("id")); // already in Message requests
                for (int i = 0; i < requested.length() && wanted.length() < 8; i++) { String id = requested.getString(i); if (id.matches("[0-9a-f]{64}") && !known.contains(id)) wanted.put(id); }
                result.put("ids", wanted);
            } else if (action.equals("packets")) {
                JSONArray requested = args.getJSONArray("ids"); if (requested.length() > 8) throw new Exception("Nearby request exceeds limit"); Set<String> wanted = new HashSet<>(); for (int i = 0; i < requested.length(); i++) wanted.add(requested.getString(i));
                JSONArray packets = new JSONArray(); for (String key : new String[]{"outbox", "envelopes"}) { JSONArray list = data.getJSONArray(key); for (int i = 0; i < list.length(); i++) { JSONObject item = list.getJSONObject(i); if (allowsNearbyEnvelope(item) && wanted.remove(item.getString("id"))) packets.put(item); } } result.put("envelopes", packets);
            } else if (action.equals("accept")) result = acceptNearby(args.getJSONObject("envelope"));
            else if (action.equals("valid")) {
                // iOS 53/249: whether the packet itself passes its checks, so a nearby phone is told "refused" only for a
                // bad packet and "try again" for anything else.
                boolean valid;
                try {
                    JSONObject envelope = args.getJSONObject("envelope"), destination = envelope.getJSONObject("data").getJSONObject("destination");
                    boolean direct = destination.getString("type").equals("direct");
                    if (!envelope.getString("id").matches("[0-9a-f]{64}") || !direct && (!destination.getString("type").equals("group") || !destination.getString("room").equals("parano1d"))) throw new Exception("Unknown nearby channel");
                    boolean own = direct && destination.getJSONObject("contact").getString("id").equals(data.getJSONObject("profile").getString("id"));
                    core(own || !direct ? "open" : "verify_envelope", new JSONObject().put("envelope", envelope));
                    valid = true;
                } catch (Exception bad) { valid = false; }
                result.put("valid", valid);
            }
            else if (action.equals("ack")) { JSONArray messages = data.getJSONArray("messages"); for (int i = 0; i < messages.length(); i++) if (messages.getJSONObject(i).getString("id").equals(args.getString("id"))) messages.getJSONObject(i).put("nearby_delivered", true); store.save(data); publishView(); }
            else if (action.equals("poll")) poll();
            else if (action.equals("updated")) publishView();
            else throw new Exception("Unknown nearby action");
            future.complete(new JSONObject(result.toString()));
        } catch (Exception error) { future.completeExceptionally(error); } }); } catch (Exception error) { future.completeExceptionally(error); }
        return future;
    }
    private static JSONObject acceptNearby(JSONObject envelope) throws Exception {
        String id = envelope.getString("id");
        if(!ChatPolicy.allows(envelope,!publicChatEnabled)) return new JSONObject().put("id",id).put("new",false);
        if (ChatHistory.wasCleared(data, id, System.currentTimeMillis())) return new JSONObject().put("id", id).put("new", false);
        for (String key : new String[]{"envelopes", "messages", "observations"}) { JSONArray list = data.getJSONArray(key); for (int i = 0; i < list.length(); i++) if (list.getJSONObject(i).getString("id").equals(id)) return new JSONObject().put("id", id).put("new", false); }
        JSONObject destination = envelope.getJSONObject("data").getJSONObject("destination"); boolean direct = destination.getString("type").equals("direct");
        if (!direct && (!destination.getString("type").equals("group") || !destination.getString("room").equals("parano1d"))) throw new Exception("Unknown nearby channel");
        boolean own = direct && destination.getJSONObject("contact").getString("id").equals(data.getJSONObject("profile").getString("id"));
        JSONObject opened = core(own || !direct ? "open" : "verify_envelope", new JSONObject().put("envelope", envelope));
        if (own) {
            // Audit 177: the same inbound gate as the online inbox, before anything is saved.
            JSONObject from = opened.getJSONObject("sender"); String route = ChatInbox.decide(data, from.getString("id"));
            if (route.equals(ChatInbox.REQUEST) && acceptedReply(from, opened.optJSONObject("message"))) route = ChatInbox.ACCEPT;
            else if (route.equals(ChatInbox.REQUEST) && !data.optBoolean("allow_chat_requests", true)) route = ChatInbox.DROP;
            if (route.equals(ChatInbox.DROP) || route.equals(ChatInbox.REQUEST) && opened.getJSONObject("message").optString("type").equals("relay_update")) {
                ChatInbox.tombstone(data, id, System.currentTimeMillis()); store.save(data); return new JSONObject().put("id", id).put("new", false);
            }
            if (route.equals(ChatInbox.REQUEST)) {
                JSONObject request = new JSONObject().put("id", id).put("chat", "d:" + from.getString("id")).put("sender", from).put("message", opened.getJSONObject("message")).put("created_ms", envelope.getJSONObject("data").getLong("created_ms")).put("status", "request").put("via_nearby", true).put("envelope", envelope);
                boolean added = ChatInbox.addRequest(requests(), request); if (added) saveRequests();
                return new JSONObject().put("id", id).put("new", added);
            }
        }
        if (own || !direct) {
            JSONObject sender = opened.getJSONObject("sender"); if (own) { addContact(sender); ChatInbox.accept(data, sender.getString("id")); }
            JSONObject message = opened.getJSONObject("message");
            JSONObject local = new JSONObject().put("id", id).put("chat", own ? "d:" + sender.getString("id") : "g:parano1d").put("sender", sender).put("message", message).put("created_ms", envelope.getJSONObject("data").getLong("created_ms")).put("status", "received").put("via_nearby", true);
            if (own && !message.getString("type").equals("relay_update")) local.put("envelope", envelope); // kept so a move can carry it signed
            if (message.getString("type").equals("relay_update")) { reserveStorage(Math.multiplyExact(4,envelope.toString().getBytes(StandardCharsets.UTF_8).length)); recordObservation(local); }
            else { if (message.getString("type").equals("transaction")) local.put("payment", core("broadcast_preview", new JSONObject().put("intent_hex", message.getString("intent_hex")))); reserveStorage(Math.multiplyExact(4,envelope.toString().getBytes(StandardCharsets.UTF_8).length)); data.getJSONArray("messages").put(local); notifyMessage(local); }
        } else reserveStorage(Math.multiplyExact(4,envelope.toString().getBytes(StandardCharsets.UTF_8).length));
        retainEnvelope(envelope); relayEnvelope(envelope); rolloverHistory(); store.save(data); queueDelivery(); publishView();
        return new JSONObject().put("id", id).put("new", true);
    }
    @Override protected void onDestroy() { nodeTimer.removeCallbacks(nodeTick); nodeTimer.removeCallbacks(reachCheck); if (reachWatch != null) try { getSystemService(android.net.ConnectivityManager.class).unregisterNetworkCallback(reachWatch); } catch (Exception ignored) { }try{unregisterReceiver(screenOff);}catch(Exception ignored){}if (appLock != null) appLock.destroy(); if (active.get() == this) {pauseNode();active.clear();} web.removeJavascriptInterface("Paramo1d"); web.destroy(); super.onDestroy(); }

    // ---- Move to another device (P1WMV1, the design notes): device to device, never a server ----
    private static final DeviceMoveFlow move = new DeviceMoveFlow(MainActivity::moveChanged);
    private byte[] pendingMoveFile;
    private static final DeviceMove.Argon2 MOVE_ARGON = (passphrase, salt, memoryKib, passes) -> WalletKeys.unhex(nativeResult(new JSONObject().put("op", "key_passphrase_derive")
        .put("passphrase", passphrase).put("salt", WalletKeys.hex(salt)).put("memory_kib", memoryKib).put("passes", passes)).getString("key"));
    private static final DeviceMoveBundle.Core MOVE_CORE = new DeviceMoveBundle.Core() {
        public String address(String seedHex, int index) throws Exception { return deriveAccount(seedHex, index); }
        public JSONObject contact(String invitation) throws Exception { return nativeResult(new JSONObject().put("op", "contact_import").put("uri", invitation)).getJSONObject("contact"); }
        public JSONObject open(JSONObject envelope, String seedHex, long nowMs) throws Exception { return nativeResult(new JSONObject().put("op", "open").put("envelope", envelope).put("seed_hex", seedHex).put("now_ms", nowMs)); }
        public JSONObject profile(String seedHex, String name) throws Exception { return nativeResult(new JSONObject().put("op", "profile").put("seed_hex", seedHex).put("name", name).put("now_ms", System.currentTimeMillis())); }
    };
    private static void moveChanged() {
        MainActivity activity = active.get(); if (activity == null) return;
        activity.runOnUiThread(() -> { if (!activity.isFinishing() && !activity.isDestroyed() && activity.pageReady) activity.web.evaluateJavascript("window.DeviceMoveUI&&DeviceMoveUI.changed()", null); });
    }
    /** This phone's own private IPv4 addresses on Wi-Fi or Ethernet (never mobile data or a VPN tunnel). */
    private static java.util.List<String> privateAddresses() {
        java.util.List<String> out = new java.util.ArrayList<>();
        try {
            for (java.net.NetworkInterface n : java.util.Collections.list(java.net.NetworkInterface.getNetworkInterfaces())) {
                String name = n.getName() == null ? "" : n.getName();
                if (!n.isUp() || n.isLoopback() || n.isVirtual() || n.isPointToPoint() || name.startsWith("rmnet") || name.startsWith("ccmni") || name.startsWith("tun") || name.startsWith("ppp")) continue;
                for (java.net.InetAddress a : java.util.Collections.list(n.getInetAddresses()))
                    if (a instanceof java.net.Inet4Address && DeviceMove.privateV4(a.getHostAddress()) && !out.contains(a.getHostAddress())) out.add(a.getHostAddress());
            }
        } catch (Exception none) { }
        return out;
    }
    private static String moveTheme() { JSONObject settings = data.optJSONObject("settings"); return settings == null ? "system" : settings.optString("theme", "system"); }
    private static JSONObject moveState() throws Exception { return move.state().put("wifi", !privateAddresses().isEmpty()).put("has_wallet", data.has("seed_hex")).put("watch_only", data.has("watch_address") && !data.has("seed_hex")); }
    /** The old device: never a cold signer, never while a payment or transfer may still settle. */
    private void moveSenderChecks() throws Exception {
        if (coldSignerMode()) throw new Exception("A cold phone never moves its key. On the other device, restore it from its written recovery key.");
        if (!data.has("seed_hex") && !data.has("watch_address")) throw new Exception("There's no wallet on this device to send.");
        if (store.unsettledPayment(System.currentTimeMillis()) || !sendingPayments.isEmpty() || paymentFlow)
            throw new Exception("A payment from this wallet may not have settled yet. Try again after it has confirmed or expired (about 2 hours after it was made).");
        if (data.has("seed_hex")) {
            JSONArray entries = AssetSend.pending(data, getFilesDir()).optJSONArray("entries");
            for (int i = 0; entries != null && i < entries.length(); i++) {
                String state = entries.getJSONObject(i).optString("state");
                if (state.equals("authorized") || state.equals("preparing")) throw new Exception("A token or NFT transfer from this wallet may not have settled yet. Try again after it has confirmed or expired.");
            }
        }
    }
    /** A fresh approval (plus the key passphrase when one is set), then the bundle from this phone's own stores. */
    private byte[] moveBundle(boolean chats, boolean androidExtras, String title) throws Exception {
        moveSenderChecks();
        if (data.has("seed_hex")) { confirmUser(title); if (store.sealed() && !passphraseEveryApproval()) confirmPassphrase(title); }
        else confirmUserOnly(title);
        moveSenderChecks(); // again, after the approval sheet
        JSONObject older = data.has("seed_hex") ? readSide(older()) : new JSONObject();
        DeviceMoveBundle.Stores s = new DeviceMoveBundle.Stores(data, older, requests(), new JSONObject(UiStore.all(this)), moveTheme(), true);
        String version = ""; try { version = getPackageManager().getPackageInfo(getPackageName(), 0).versionName; } catch (Exception unknown) { }
        return DeviceMoveBundle.build(s, store.sealed(), chats, androidExtras, getPackageName().endsWith(".wallet") ? "official" : "internal", version, System.currentTimeMillis());
    }
    /** Import: everything checked first on copies; only then saved. Adds only, replaces nothing. */
    private JSONObject moveImport() throws Exception {
        if (coldSignerMode()) throw new Exception("A cold phone doesn't take part in a move.");
        JSONObject b = move.bundle();
        boolean fresh = !data.has("seed_hex");
        JSONArray wallets = b.optJSONArray("wallets");
        if (fresh && wallets != null && wallets.length() > 0) requireRestoreIdentity(wallets.getJSONObject(0).optString("address"));
        JSONObject uiBefore = new JSONObject(UiStore.all(this));
        DeviceMoveBundle.Stores s = new DeviceMoveBundle.Stores(new JSONObject(data.toString()), new JSONObject(readSide(older()).toString()), new JSONObject(requests().toString()),
            new JSONObject(uiBefore.toString()), moveTheme(), !fresh);
        JSONObject summary = DeviceMoveBundle.apply(b, s, MOVE_CORE, System.currentTimeMillis());
        boolean newIdentity = summary.optBoolean("new_identity");
        if (newIdentity) WalletAccounts.ensure(s.data);
        if (summary.has("watch_only") && !s.data.has("watch_key")) s.data.put("watch_key", randomHex(32));
        if (fresh) { if (s.data.optJSONObject("settings") == null) s.data.put("settings", new JSONObject()); s.data.getJSONObject("settings").put("theme", s.theme); }
        // The main store first: a crash can repeat an import (which adds nothing twice), never lose one.
        data = s.data; store.save(data);
        older().save(s.older);
        requests = s.requests; saveRequests();
        for (java.util.Iterator<String> it = s.ui.keys(); it.hasNext(); ) { String key = it.next(); String value = s.ui.optString(key); if (!value.equals(uiBefore.optString(key, null))) UiStore.set(this, key, value); }
        if (fresh) { final String theme = s.theme; getSharedPreferences("interface", MODE_PRIVATE).edit().putString("theme", theme).apply(); runOnUiThread(() -> applySystemTheme(theme)); }
        if (newIdentity || summary.has("watch_only")) { data.put("chain", new JSONObject()); clearWalletCaches(); store.save(data); }
        if (newIdentity) { SecureStore.restored(application); ensureDefaultDelivery(); askNotificationPermission(); }
        move.imported(summary);
        publishView();
        return moveState();
    }
    /** Move to another device: before the identity and watch-only gates (a new phone has no wallet yet; a watch-only phone moves its address). */
    private Object moveOp(String op, JSONObject request) throws Exception {
        switch (op) {
            case "scan_qr": {
                // The camera, for a move code only: the same scanner as every other QR, without needing a wallet.
                String scanId = request.getString("scan_id");
                if (!scanId.matches("[0-9]{1,12}")) throw new Exception("Scan again.");
                if (pendingScanId != null) throw new Exception("Finish the current scan first.");
                pendingScanKind = "move"; pendingScanId = scanId;
                runOnUiThread(() -> {
                    try {
                        if (appLock.needsUnlock() || !visible) throw new Exception("Unlock Parano1d before scanning.");
                        com.journeyapps.barcodescanner.ScanOptions options = new com.journeyapps.barcodescanner.ScanOptions()
                            .setDesiredBarcodeFormats(com.journeyapps.barcodescanner.ScanOptions.QR_CODE)
                            .setCaptureActivity(QrScanActivity.class).setBeepEnabled(false).setBarcodeImageEnabled(false).setOrientationLocked(false)
                            .setPrompt("Point your camera at the code on your other device.");
                        startActivityForResult(options.createScanIntent(this).putExtra("paramo1d.scan.kind", "move"), QR_SCAN_REQUEST);
                    } catch (Exception unavailable) {
                        pendingScanId = null; pendingScanKind = null;
                        try { deliverScan(new JSONObject().put("scan_id", scanId).put("error", "The camera could not be opened.")); } catch (Exception ignored) { }
                    }
                });
                return new JSONObject().put("opening", true);
            }
                case "move_state": return moveState();
                case "move_screen_bright": {
                    // Full brightness while a move code shows, also on a phone with no wallet yet.
                    final boolean on = request.getBoolean("on");
                    runOnUiThread(() -> {
                        android.view.WindowManager.LayoutParams attrs = getWindow().getAttributes();
                        attrs.screenBrightness = on ? 1f : android.view.WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE; getWindow().setAttributes(attrs);
                        if (on) getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); else getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                    });
                    return new JSONObject().put("on", on);
                }
                case "move_receive_start": {
                    if (coldSignerMode()) throw new Exception("A cold phone doesn't take part in a move. Restore it from its written recovery key.");
                    move.startReceive("android", request.optBoolean("qr_only") ? new java.util.ArrayList<>() : privateAddresses(), DeviceMoveFlow.LISTEN);
                    return moveState();
                }
                case "move_receive_from_sender": {
                    // A computer has no camera: it shows its own code (P1WMV1:S) and this phone connects to it (the design notes).
                    if (coldSignerMode()) throw new Exception("A cold phone doesn't take part in a move. Restore it from its written recovery key.");
                    move.startReceiveFromSender(request.getString("offer"), DeviceMoveFlow.DIAL);
                    return moveState();
                }
                case "move_send_start": moveSenderChecks(); move.startSend(request.getString("offer"), DeviceMoveFlow.DIAL); return moveState();
                case "move_hello": move.helloScanned(request.getString("text")); return moveState();
                case "move_frames": move.framesScanned(android.util.Base64.decode(request.getString("body"), android.util.Base64.NO_WRAP)); return moveState();
                case "move_confirm": {
                    // Two typed codes (spec §1.3): the new device takes code S, the old device code R; five tries each.
                    if ("receive".equals(move.role())) { move.confirmReceive(request.optString("code")); return moveState(); }
                    if (!"send".equals(move.role())) throw new Exception("Start a move first.");
                    move.checkReceiverCode(request.optString("code")); // before the approval sheet: nothing is sealed or shown until R matches
                    boolean toAndroid = "android".equals(move.peerPlatform()), chats = request.optBoolean("chats", true);
                    move.confirmSend(moveBundle(chats, toAndroid, "Move or sync devices"));
                    if (!toAndroid) {
                        // Messages and contacts saved before this version have no signed copy for another kind of device: say so.
                        int[] left = DeviceMoveBundle.leftBehind(new DeviceMoveBundle.Stores(data, data.has("seed_hex") ? readSide(older()) : null, requests(), null, null, true));
                        if (!chats) left[0] = 0;
                        move.note(DeviceMoveBundle.leftBehindNote(left));
                    }
                    return moveState();
                }
                case "move_frames_shown": move.framesShown(); return moveState();
                case "move_import": return moveImport();
                case "move_cancel": move.cancel(); if (pendingMoveFile != null) java.util.Arrays.fill(pendingMoveFile, (byte) 0); pendingMoveFile = null; return moveState();
                case "move_file_save": {
                    String passphrase = request.getString("passphrase"); DeviceMove.checkPassphrase(passphrase);
                    if (!passphrase.equals(request.optString("again"))) throw new Exception("The two passphrases don't match.");
                    byte[] sealed = DeviceMoveFlow.sealFile(passphrase, moveBundle(request.optBoolean("chats", true), true, "Save an encrypted backup file"), MOVE_ARGON);
                    if (pendingMoveFile != null) java.util.Arrays.fill(pendingMoveFile, (byte) 0);
                    pendingMoveFile = sealed;
                    runOnUiThread(() -> { backupPickerActive = true; startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("application/octet-stream").putExtra(Intent.EXTRA_TITLE, "Parano1d backup.p1wbackup"), 45); });
                    return new JSONObject().put("saving", true);
                }
                case "move_file_choose": runOnUiThread(() -> { backupPickerActive = true; startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), 46); }); return new JSONObject().put("choosing", true);
                case "move_file_unlock": move.fileUnlock(request.getString("passphrase"), MOVE_ARGON); return moveState();
                case "move_scan_frames": {
                    String scanId = request.getString("scan_id"), session = move.state().optString("session");
                    if (!scanId.matches("[0-9]{1,12}") || !session.matches("[0-9a-f]{32}")) throw new Exception("Confirm the code first.");
                    if (pendingScanId != null) throw new Exception("Finish the current scan first.");
                    pendingScanId = scanId; pendingScanKind = "move";
                    runOnUiThread(() -> {
                        try { if (appLock.needsUnlock() || !visible) throw new Exception("Unlock"); startActivityForResult(new Intent(this, ColdScanActivity.class).putExtra(ColdScanActivity.MOVE_SESSION, session), COLD_SCAN_REQUEST); }
                        catch (Exception unavailable) { pendingScanId = null; pendingScanKind = null; try { deliverScan(new JSONObject().put("scan_id", scanId).put("error", "The camera could not be opened.")); } catch (Exception ignored) { } }
                    });
                    return new JSONObject().put("opening", true);
                }
                default: throw new Exception("Unknown application action");
        }
    }
    private void deliverScan(JSONObject result) {
        String script = "window.paramo1dScanResult(" + result.toString() + ")";
        runOnUiThread(() -> { if (!isFinishing() && !isDestroyed() && pageReady) web.evaluateJavascript(script, null); });
    }
    private void applyCapturePolicy() {
        boolean allow = getSharedPreferences("interface", MODE_PRIVATE).getBoolean("allow_screenshots", false);
        if (!secretOnScreen && (allow || BuildConfig.DEBUG && appLock != null && !appLock.needsUnlock())) getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
        else getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
    }
    private void applySystemTheme(String selected) {
        boolean world = selected.equals("world"), cyber = selected.equals("cyber"), terminal = selected.equals("terminal"), dark = world || cyber || terminal || selected.equals("dark") || selected.equals("system") && (getResources().getConfiguration().uiMode & android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES;
        int paper=world?Color.BLACK:terminal?TerminalLook.paper(getSharedPreferences("interface",MODE_PRIVATE).getBoolean("orange",false)):cyber?Color.rgb(6,15,12):dark?Color.rgb(2,7,6):Color.rgb(244,247,245);
        getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(paper));
        getWindow().getDecorView().setBackgroundColor(paper);
        if(root!=null) root.setBackgroundColor(paper);
        if(launchScreen!=null) launchScreen.setBackgroundColor(paper);
        if(web!=null) web.setBackgroundColor(paper);
        getWindow().setStatusBarColor(paper);
        getWindow().setNavigationBarColor(paper);
        if(android.os.Build.VERSION.SDK_INT>=29) {
            getWindow().setStatusBarContrastEnforced(false);
            getWindow().setNavigationBarContrastEnforced(false);
        }
        if(android.os.Build.VERSION.SDK_INT>=30) {
            android.view.WindowInsetsController controller=getWindow().getInsetsController();
            if(controller!=null) {
                int appearance=android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS | android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
                controller.setSystemBarsAppearance(dark?0:appearance,appearance);
            }
        } else {
            int mask=android.view.View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | android.view.View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
            int flags=getWindow().getDecorView().getSystemUiVisibility();
            getWindow().getDecorView().setSystemUiVisibility((flags & ~mask) | (dark?0:mask));
        }
    }
    @Override public void onConfigurationChanged(android.content.res.Configuration configuration) {
        super.onConfigurationChanged(configuration);
        applySystemTheme(getSharedPreferences("interface",MODE_PRIVATE).getString("theme","system"));
        if(root!=null) root.requestApplyInsets();
    }
    @Override public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if(level>=android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW && level!=android.content.ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) {
            try { NativeCore.call(new JSONObject().put("op","node_trim_memory").toString()); } catch(Throwable ignored) {}
        }
    }
    // Android 13+ (and always at targetSdk 36): back arrives through OnBackInvokedDispatcher, not onBackPressed().
    // Order is unchanged: open sheet/modal -> chat -> previous tab -> leave the app (moved to back, not closed).
    private android.window.OnBackInvokedCallback backCallback;
    private void registerBackHandler() {
        if (android.os.Build.VERSION.SDK_INT < 33 || backCallback != null) return;
        backCallback = this::handleBack;
        getOnBackInvokedDispatcher().registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, backCallback);
    }
    private void handleBack() {
        if (approvalOverlay != null) { closeApprovalSheet(); return; }
        if (appLock.needsUnlock() || web == null || !pageReady) { moveTaskToBack(true); return; }
        web.evaluateJavascript("window.paramo1dBack ? window.paramo1dBack() : false", handled -> {
            if (!"true".equals(handled)) moveTaskToBack(true);
        });
    }
    @SuppressWarnings("deprecation")
    @Override public void onBackPressed() { handleBack(); }

    // ---- Wear OS companion hooks (WatchBridge) ----
    static void onWorker(Runnable work) {
        try { chatWorker.execute(work); }
        catch (java.util.concurrent.RejectedExecutionException full) {
            new Thread(() -> { try { ((ThreadPoolExecutor) chatWorker).getQueue().put(work); } catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); } }).start();
        }
    }
    static synchronized void ensureInitialized(android.content.Context context) {
        if (application == null) application = context.getApplicationContext();
        if (store == null) store = new SecureStore(application);
    }
    /** Live wallet state. Call only on the state worker (onWorker). */
    static JSONObject watchData() throws Exception {
        if (data == null) {
            if (store == null) throw new Exception("Open Parano1d on your phone once.");
            data = store.read(); initializeFields();
        }
        return data;
    }
    /** Runs a node/wallet action for the watch. Returns false when no phone activity is available. */
    static boolean watchChainCall(String id, JSONObject request) throws Exception {
        MainActivity activity = active.get();
        if (activity == null || activity.isDestroyed() || activity.isFinishing()) return false;
        activity.startChainAction(id, request);
        return true;
    }
    static void watchSendMessage(String chat, JSONObject message) throws Exception {
        sendMessage(chat, message); flushOutbox(); store.save(data); publishView();
    }
    static boolean communityPaused() { return !publicChatEnabled; }

    // ---- Backup chain endpoints (iOS 161 parity). Endpoint mode only: Paranoid mode talks to peers. ----
    private static final java.util.regex.Pattern ENDPOINT_FAILURE = java.util.regex.Pattern.compile("(?i)(time[d ]?out|connect|resolve|unreachable|network|endpoint|http|status [45]|refused|reset|tls|ssl|eof|unavailable|bad gateway|too many requests)");
    static final String BUILT_IN_RPC = "https://chat.parano1d.org/chain";
    /** iOS 226/31 (update 1 Dec): the website's JSON-RPC proxy to the full-history nodes. The public node keeps only
     *  ~50 blocks, so older receipts could never be fetched. Until the proxy exists it answers 405 at once and the next
     *  endpoint is used. It only serves data this phone verifies; it never grants trust. */
    static final String HISTORY_RPC = "https://parano1dworld.com/api/chain-rpc";
    /** A node's bare block without native openings (the token records' openings), so it can't be decoded into a receipt. */
    static boolean missingOpening(String message) { return message != null && message.contains("MissingOpening"); }
    static JSONObject withEndpoints(JSONObject settings, JSONObject args) throws Exception {
        if (args.optBoolean("paranoid_mode")) return nativeResult(args);
        // Private privacy level (iOS 68): wallet data from blockchain peers only, the same verified route as Parano1d mode.
        if (!privacyAllows("wallet_via_nodes")) return nativeResult(new JSONObject(args.toString()).put("paranoid_mode", true));
        java.util.ArrayList<String> endpoints = new java.util.ArrayList<>();
        String primary = settings.optString("rpc"); if (!primary.isEmpty()) endpoints.add(primary);
        JSONArray backups = settings.optJSONArray("rpc_backups");
        if (backups != null) for (int i = 0; i < backups.length() && i < 3; i++) { String endpoint = backups.optString(i); if (!endpoint.isEmpty() && !endpoints.contains(endpoint)) endpoints.add(endpoint); }
        // Your own node first, then your backups, and the built-in endpoint always last, so the wallet keeps
        // working if your node is down. Each endpoint only serves data this phone verifies; none can sign.
        if (!endpoints.contains(BUILT_IN_RPC)) endpoints.add(BUILT_IN_RPC);
        if (!endpoints.contains(HISTORY_RPC)) endpoints.add(endpoints.indexOf(BUILT_IN_RPC), HISTORY_RPC);
        // Sending a payment (iOS design): every endpoint in order in one call, then, if none accepts it, the same
        // signed bytes go directly to mainnet peers (paramo1d broadcast_send with rpc_endpoints and artifacts).
        // Balance and other reads only fail over between endpoints, as on iOS.
        if ("broadcast_send".equals(args.optString("op"))) {
            JSONArray list = new JSONArray(); for (String endpoint : endpoints) list.put(endpoint);
            return nativeResult(new JSONObject(args.toString()).put("rpc", endpoints.get(0)).put("rpc_endpoints", list));
        }
        Exception last = null;
        for (String endpoint : endpoints) {
            try { return nativeResult(new JSONObject(args.toString()).put("rpc", endpoint)); }
            catch (Exception error) {
                last = error;
                String message = error.getMessage() == null ? "" : error.getMessage();
                // 14 Dec (website reply, getBlock MissingOpening): a node's getBlock is the bare block, without the openings
                // of token records (stakes, token sends), so its receipt can't be built from it. Peers serve the full body
                // (cached_body_with_hint); the same answer is then checked against this phone's verified headers.
                if (missingOpening(message)) { android.util.Log.i("Parano1dNode", "Block without token openings; asking mainnet peers"); break; }
                if (!ENDPOINT_FAILURE.matcher(message).find()) throw error; // a wallet or consensus answer, not an unreachable endpoint
                android.util.Log.i("Parano1dNode", "Chain endpoint failed; trying the next one");
            }
        }
        // iOS 175/176: if no node answers, balance and payment preparation fall back to mainnet peers (the Peers
        // route), which this phone verifies the same way. Sending already falls back inside broadcast_send.
        try {
            JSONObject viaPeers = new JSONObject(args.toString()).put("paranoid_mode", true);
            viaPeers.remove("rpc");
            JSONObject result = nativeResult(viaPeers);
            android.util.Log.i("Parano1dNode", "No chain endpoint answered; answered by mainnet peers");
            return result;
        } catch (Exception peersFailed) { throw last; }
    }
}
