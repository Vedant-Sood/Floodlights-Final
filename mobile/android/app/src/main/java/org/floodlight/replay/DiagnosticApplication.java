package org.floodlight.replay;

import android.app.Application;

/** Holds cleanup state across activity recreation; no sensor samples are stored here. */
public final class DiagnosticApplication extends Application {
    final CaptureLease<AudioProbe> microphone = new CaptureLease<>();
    private boolean cameraReleaseFailed;
    private boolean toneReleaseFailed;

    synchronized void markCameraReleaseFailed() { cameraReleaseFailed = true; }
    synchronized boolean cameraReleaseFailed() { return cameraReleaseFailed; }
    synchronized void markToneReleaseFailed() { toneReleaseFailed = true; }
    synchronized boolean toneReleaseFailed() { return toneReleaseFailed; }
}
