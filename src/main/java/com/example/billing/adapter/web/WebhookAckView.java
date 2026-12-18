package com.example.billing.adapter.web;

/**
 * Answer to an accepted gateway webhook.
 */
public record WebhookAckView(String eventId, String outcome) {
}
