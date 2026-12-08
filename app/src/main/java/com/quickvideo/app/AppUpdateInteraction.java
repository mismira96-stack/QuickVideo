package com.quickvideo.app;

/** Consent cancellation remains visible until an explicit retry, in either lifecycle order. */
final class AppUpdateInteraction {
    private boolean consentPending, cancelled;
    void beginConsent() { consentPending=true; cancelled=false; }
    void consentResult(boolean accepted) { consentPending=false; cancelled=!accepted; }
    void explicitRetry() { cancelled=false; }
    void flowFailed() { consentPending=false; cancelled=false; }
    void installEvent() { consentPending=false; cancelled=false; }
    boolean refreshOnResume() { return !consentPending && !cancelled; }
    boolean consentPending() { return consentPending; }
    boolean cancelled() { return cancelled; }
    void restore(boolean pending, boolean wasCancelled) { consentPending=pending; cancelled=wasCancelled; }
}
