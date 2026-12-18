package com.example.billing.adapter.scheduling;

import com.example.billing.application.RetryPause;
import java.time.Duration;

/**
 * Pause between gateway calls on the calling thread; an interrupt ends the pause and keeps the interrupt flag.
 */
public class ThreadSleepPause implements RetryPause {

    @Override
    public boolean await(Duration duration) {
        try {
            Thread.sleep(duration);
            return true;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return false;
        }
    }
}
