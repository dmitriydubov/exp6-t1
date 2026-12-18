package com.example.billing.adapter.web;

/**
 * Counters of a reconciliation run.
 */
public record ReconcileView(int checked, int succeeded, int failed, int stillPending) {
}
