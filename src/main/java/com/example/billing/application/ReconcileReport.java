package com.example.billing.application;

import java.util.Collections;
import java.util.List;

/**
 * Counters of a reconciliation run; a record closed elsewhere during the run counts only as checked.
 */
public record ReconcileReport(int checked, int succeeded, int failed, int stillPending) {

    public static ReconcileReport of(List<ReconcileMark> marks) {
        return new ReconcileReport(
                marks.size(),
                Collections.frequency(marks, ReconcileMark.SUCCEEDED),
                Collections.frequency(marks, ReconcileMark.FAILED),
                Collections.frequency(marks, ReconcileMark.STILL_PENDING)
        );
    }
}
