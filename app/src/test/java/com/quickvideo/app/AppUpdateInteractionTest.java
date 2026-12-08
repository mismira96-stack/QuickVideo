package com.quickvideo.app;

import org.junit.Test;
import static org.junit.Assert.*;
public class AppUpdateInteractionTest {
    @Test public void cancellationBeforeResumeRemainsUntilExplicitRetry() {
        AppUpdateInteraction flow=new AppUpdateInteraction();
        flow.beginConsent(); flow.consentResult(false);
        assertFalse(flow.refreshOnResume()); assertFalse(flow.refreshOnResume());
        flow.explicitRetry(); assertTrue(flow.refreshOnResume());
    }
    @Test public void resumeBeforeCancellationAlsoCannotOverwriteTheResult() {
        AppUpdateInteraction flow=new AppUpdateInteraction(); flow.beginConsent();
        assertFalse(flow.refreshOnResume());
        flow.consentResult(false); assertFalse(flow.refreshOnResume());
        flow.installEvent(); assertTrue(flow.refreshOnResume());
    }
    @Test public void acceptedOrFailedLaunchCanRefreshWithoutPromptLoop() {
        AppUpdateInteraction flow=new AppUpdateInteraction(); flow.beginConsent();
        flow.consentResult(true); assertTrue(flow.refreshOnResume());
        flow.beginConsent(); flow.flowFailed(); assertTrue(flow.refreshOnResume());
    }
    @Test public void recreationKeepsPendingOrCancelledConsent() {
        AppUpdateInteraction old=new AppUpdateInteraction(); old.beginConsent();
        AppUpdateInteraction recreated=new AppUpdateInteraction();
        recreated.restore(old.consentPending(),old.cancelled()); assertFalse(recreated.refreshOnResume());
        recreated.consentResult(false);
        AppUpdateInteraction again=new AppUpdateInteraction();
        again.restore(recreated.consentPending(),recreated.cancelled());
        assertTrue(again.cancelled()); assertFalse(again.refreshOnResume());
    }
}
