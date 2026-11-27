package com.agentfun.core;

import com.agentfun.api.Provider;

/**
 * How to reach one provider, and which optional request fields it accepts.
 * Sources: Anthropic's Messages API; Moonshot's Anthropic-compatible endpoint
 * (platform.kimi.ai/docs/api/messages); Ollama's Anthropic compatibility (docs.ollama.com).
 *
 * @param origin             scheme and host
 * @param path               put between the origin and /v1/messages
 * @param bearerAuth         pass the key with authToken(...) (Kimi documents a Bearer token);
 *                           otherwise apiKey(...). SDK 3.14 sends both as "Authorization: Bearer"
 * @param sendsThinking      accepts the "thinking" field (Kimi controls thinking through effort)
 * @param sendsCacheControl  accepts top-level "cache_control"
 * @param sendsToolErrorFlag accepts "is_error" on tool results; otherwise the result text says "Error:"
 * @param usesKeyFile        needs a key file; a local server takes any placeholder
 */
record ProviderSetup(String origin, String path, boolean bearerAuth, boolean sendsThinking,
                     boolean sendsCacheControl, boolean sendsToolErrorFlag, boolean usesKeyFile) {

    static ProviderSetup of(Provider provider) {
        return switch (provider) {
            case ANTHROPIC -> new ProviderSetup("https://api.anthropic.com", "", false, true, true, true, true);
            case KIMI -> new ProviderSetup("https://api.moonshot.ai", "/anthropic", true, false, true, false, true);
            case LOCAL -> new ProviderSetup("http://127.0.0.1:11434", "", false, false, false, false, false);
        };
    }

    /** @param originOverride null for the real provider; a fake server's address in tests */
    String baseUrl(String originOverride) {
        return (originOverride != null ? originOverride : origin) + path;
    }
}
