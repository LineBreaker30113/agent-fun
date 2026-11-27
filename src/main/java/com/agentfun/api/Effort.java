package com.agentfun.api;

import java.util.Locale;

/**
 * How hard the model thinks before answering. Higher effort means better answers on hard
 * problems, but more tokens and more time.
 */
public enum Effort {
    LOW, MEDIUM, HIGH, XHIGH, MAX;

    @Override
    public String toString() {
        return name().toLowerCase(Locale.ROOT);
    }
}
