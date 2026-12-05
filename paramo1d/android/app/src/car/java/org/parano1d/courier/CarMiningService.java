package org.parano1d.courier;

import android.content.Intent;
import android.content.pm.ApplicationInfo;
import androidx.annotation.NonNull;
import androidx.car.app.CarAppService;
import androidx.car.app.Screen;
import androidx.car.app.Session;
import androidx.car.app.validation.HostValidator;

/**
 * Android Auto mining screen (IoT category). Shows the person's own paired mining computers and, only when they
 * turned it on in Settings → Voice & car, a one-touch Start or Stop. The phone never mines; it sends the same
 * signed status, start and stop commands as the Mining tab.
 */
public final class CarMiningService extends CarAppService {
    @NonNull @Override public HostValidator createHostValidator() {
        // Debug builds accept any host (the Desktop Head Unit); release builds accept only Google's known car hosts.
        if ((getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE) != 0) return HostValidator.ALLOW_ALL_HOSTS_VALIDATOR;
        return new HostValidator.Builder(getApplicationContext()).addAllowedHosts(androidx.car.app.R.array.hosts_allowlist_sample).build();
    }

    @NonNull @Override public Session onCreateSession() {
        return new Session() {
            @NonNull @Override public Screen onCreateScreen(@NonNull Intent intent) { return new CarMiningScreen(getCarContext()); }
        };
    }
}
