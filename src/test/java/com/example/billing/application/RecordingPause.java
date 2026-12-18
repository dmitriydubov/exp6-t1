package com.example.billing.application;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * Pause double: records requested durations without waiting; {@link #interruptAfter} imitates an interrupt.
 */
public final class RecordingPause implements RetryPause {

    public final List<Duration> durations = new ArrayList<>();
    private int completedBeforeInterrupt = Integer.MAX_VALUE;

    @Override
    public boolean await(Duration duration) {
        durations.add(duration);
        return durations.size() <= completedBeforeInterrupt;
    }

    public void interruptAfter(int completedPauses) {
        this.completedBeforeInterrupt = completedPauses;
    }
}
