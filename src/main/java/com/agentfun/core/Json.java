package com.agentfun.core;

import com.anthropic.core.ObjectMappers;

/** Turns SDK objects into JSON text for the listeners. */
final class Json {

    private Json() {
    }

    static String pretty(Object value) {
        try {
            return ObjectMappers.jsonMapper().writerWithDefaultPrettyPrinter().writeValueAsString(value);
        } catch (Exception e) {
            return String.valueOf(value);
        }
    }

    static String compact(Object value) {
        try {
            return ObjectMappers.jsonMapper().writeValueAsString(value);
        } catch (Exception e) {
            return String.valueOf(value);
        }
    }
}
