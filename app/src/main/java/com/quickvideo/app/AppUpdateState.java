package com.quickvideo.app;
import com.google.android.play.core.install.model.InstallStatus;
import com.google.android.play.core.install.model.UpdateAvailability;

/** No media/editor state. Unknown availability is never described as up-to-date. */
final class AppUpdateState {
    enum Status { CHECKING, CURRENT, AVAILABLE, DOWNLOADING, READY, INSTALLING, STORE_ONLY, RETRY }
    static Status resolve(boolean production, int availability, int install, boolean flexibleAllowed) {
        if (!production) return Status.STORE_ONLY;
        if (install == InstallStatus.INSTALLED) return Status.CURRENT;
        if (install == InstallStatus.DOWNLOADED) return Status.READY;
        if (install == InstallStatus.INSTALLING) return Status.INSTALLING;
        if (install == InstallStatus.PENDING || install == InstallStatus.DOWNLOADING) return Status.DOWNLOADING;
        if (install == InstallStatus.FAILED || install == InstallStatus.CANCELED) return Status.RETRY;
        if (availability == UpdateAvailability.UPDATE_AVAILABLE)
            return flexibleAllowed ? Status.AVAILABLE : Status.STORE_ONLY;
        if (availability == UpdateAvailability.UPDATE_NOT_AVAILABLE) return Status.CURRENT;
        return Status.RETRY;
    }
    static boolean knownProgress(int install, long total) {
        return install == InstallStatus.DOWNLOADING && total > 0;
    }
    static int progress(long bytes, long total) {
        if (total <= 0 || bytes <= 0) return 0;
        return (int) Math.min(100d, (double) bytes * 100d / total);
    }
}
