package com.omerniv.webhookdelivery.delivery;

/** How one attempt ended. {@code statusCode} is NO_RESPONSE after a timeout or connection error. */
record AttemptResult(int statusCode, String retryAfter, String description) {

    static final int NO_RESPONSE = 0;

    static AttemptResult response(int statusCode, String retryAfter) {
        return new AttemptResult(statusCode, retryAfter, "HTTP " + statusCode);
    }

    static AttemptResult noResponse(String description) {
        return new AttemptResult(NO_RESPONSE, null, description);
    }
}
