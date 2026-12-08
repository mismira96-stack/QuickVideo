package com.quickvideo.app;
import org.junit.Test;
import static org.junit.Assert.*;
import com.google.android.play.core.install.model.InstallStatus;
import com.google.android.play.core.install.model.UpdateAvailability;

public class AppUpdateStateTest {
    @Test public void onlyConfirmedNotAvailableIsCurrent() {
        assertEquals(AppUpdateState.Status.CURRENT, AppUpdateState.resolve(true, UpdateAvailability.UPDATE_NOT_AVAILABLE, InstallStatus.UNKNOWN, false));
        assertEquals(AppUpdateState.Status.RETRY, AppUpdateState.resolve(true, UpdateAvailability.UNKNOWN, InstallStatus.UNKNOWN, false));
        assertEquals(AppUpdateState.Status.AVAILABLE, AppUpdateState.resolve(true, UpdateAvailability.UPDATE_AVAILABLE, InstallStatus.UNKNOWN, true));
        assertEquals(AppUpdateState.Status.STORE_ONLY, AppUpdateState.resolve(true, UpdateAvailability.UPDATE_AVAILABLE, InstallStatus.UNKNOWN, false));
    }
    @Test public void restoredDownloadsTakePrecedenceAndNeverRestartAutomatically() {
        assertEquals(AppUpdateState.Status.READY, AppUpdateState.resolve(true, UpdateAvailability.UPDATE_NOT_AVAILABLE, InstallStatus.DOWNLOADED, false));
        assertEquals(AppUpdateState.Status.DOWNLOADING, AppUpdateState.resolve(true, UpdateAvailability.UPDATE_AVAILABLE, InstallStatus.DOWNLOADING, true));
        assertEquals(AppUpdateState.Status.DOWNLOADING, AppUpdateState.resolve(true, 0, InstallStatus.PENDING, false));
        assertEquals(AppUpdateState.Status.INSTALLING, AppUpdateState.resolve(true, 0, InstallStatus.INSTALLING, false));
        assertEquals(AppUpdateState.Status.RETRY, AppUpdateState.resolve(true, 0, InstallStatus.FAILED, false));
        assertEquals(AppUpdateState.Status.RETRY, AppUpdateState.resolve(true, 0, InstallStatus.CANCELED, false));
    }
    @Test public void installedIsNotReportedAsFailedAndUnknownSizeHasNoPercentage() {
        assertEquals(AppUpdateState.Status.CURRENT, AppUpdateState.resolve(true, UpdateAvailability.UNKNOWN, InstallStatus.INSTALLED, false));
        assertFalse(AppUpdateState.knownProgress(InstallStatus.PENDING, 100));
        assertFalse(AppUpdateState.knownProgress(InstallStatus.DOWNLOADING, 0));
        assertFalse(AppUpdateState.knownProgress(InstallStatus.DOWNLOADING, -1));
        assertTrue(AppUpdateState.knownProgress(InstallStatus.DOWNLOADING, 100));
    }
    @Test public void debugNeverClaimsProductionIsCurrent() {
        assertEquals(AppUpdateState.Status.STORE_ONLY, AppUpdateState.resolve(false, UpdateAvailability.UPDATE_NOT_AVAILABLE, InstallStatus.UNKNOWN, false));
    }
    @Test public void progressHandlesUnknownTotalsAndLargeFiles() {
        assertEquals(0, AppUpdateState.progress(1, 0));
        assertEquals(0, AppUpdateState.progress(-1, 100));
        assertEquals(50, AppUpdateState.progress(Long.MAX_VALUE/2, Long.MAX_VALUE));
        assertEquals(100, AppUpdateState.progress(200, 100));
    }
}
