package org.parano1d.courier;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import androidx.core.app.RemoteInput;

/** Reply and Mark as read from an Android Auto message notification. Not exported; reached only through the app's own PendingIntents. */
public final class CarMessageReceiver extends BroadcastReceiver {
    static final String REPLY = "org.parano1d.courier.CAR_REPLY", READ = "org.parano1d.courier.CAR_READ";
    @Override public void onReceive(Context context, Intent intent) {
        I18n.init(context);
        String chat = intent.getStringExtra("chat"); int id = intent.getIntExtra("notification", 0);
        if (chat == null || !chat.matches("d:[0-9a-f]{64}")) return;
        if (READ.equals(intent.getAction())) { MainActivity.carMarkRead(context, chat, id); return; }
        if (!REPLY.equals(intent.getAction())) return;
        Bundle input = RemoteInput.getResultsFromIntent(intent);
        CharSequence spoken = input == null ? null : input.getCharSequence(MainActivity.CAR_REPLY_KEY);
        final PendingResult pending = goAsync();
        MainActivity.carReply(context, chat, id, spoken == null ? "" : spoken.toString(), pending::finish);
    }
}
