package com.agentfun.core;

import com.agentfun.api.Provider;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.util.EnumSet;
import java.util.Set;

/**
 * Reads a provider's API key from a file that contains only the key.
 *
 * <pre>
 *   Anthropic   ~/.config/agent-fun/api-key        (or $AGENT_FUN_ANTHROPIC_KEY_FILE)
 *   Kimi        ~/.config/agent-fun/kimi-api-key   (or $AGENT_FUN_KIMI_KEY_FILE)
 *   Local       no key
 * </pre>
 *
 * A key file must not be readable or writable by other users (mode 600), like an SSH private
 * key. Error messages never contain the key.
 */
public final class ApiKeyFile {

    private static final Set<PosixFilePermission> OTHERS = EnumSet.of(
            PosixFilePermission.GROUP_READ, PosixFilePermission.GROUP_WRITE, PosixFilePermission.GROUP_EXECUTE,
            PosixFilePermission.OTHERS_READ, PosixFilePermission.OTHERS_WRITE, PosixFilePermission.OTHERS_EXECUTE);

    private ApiKeyFile() {
    }

    /** The environment variable that points to another key file for this provider. */
    public static String variable(Provider provider) {
        return "AGENT_FUN_" + provider.name() + "_KEY_FILE";
    }

    public static Path location(Provider provider) {
        String override = System.getenv(variable(provider));
        if (override != null && !override.isBlank()) {
            return Path.of(override);
        }
        String name = switch (provider) {
            case ANTHROPIC -> "api-key";
            case KIMI -> "kimi-api-key";
            case LOCAL -> throw new IllegalArgumentException("The local provider needs no key.");
        };
        return Path.of(System.getProperty("user.home"), ".config", "agent-fun", name);
    }

    public static boolean exists(Provider provider) {
        return provider != Provider.LOCAL && Files.isRegularFile(location(provider));
    }

    /** Returns the key, or throws with a message that is safe to show and says how to fix it. */
    public static String read(Provider provider) throws IOException {
        Path file = location(provider);
        if (!Files.exists(file)) {
            throw new IOException("No " + provider.displayName() + " API key file at " + file + "\n\n"
                    + whereToGetKey(provider) + "\n\n" + howToCreate(file));
        }
        if (!Files.isRegularFile(file)) {
            throw new IOException(file + " is not a regular file.");
        }
        try {
            Set<PosixFilePermission> permissions = Files.getPosixFilePermissions(file);
            permissions.retainAll(OTHERS);
            if (!permissions.isEmpty()) {
                throw new IOException(file + " can be read or changed by other users.\n\n"
                        + "Fix it with:\n  chmod 600 '" + file + "'");
            }
        } catch (UnsupportedOperationException e) {
            // Not a POSIX file system (Windows): there is nothing to check.
        }
        String key = Files.readString(file, StandardCharsets.UTF_8).strip();
        if (key.isEmpty()) {
            throw new IOException(file + " is empty.\n\n" + howToCreate(file));
        }
        if (key.chars().anyMatch(Character::isWhitespace)) {
            throw new IOException(file + " must contain only the key, on one line.");
        }
        return key;
    }

    private static String whereToGetKey(Provider provider) {
        return switch (provider) {
            case ANTHROPIC -> "Get a key in the Claude Console (platform.claude.com), under API keys.";
            case KIMI -> "Get a key on the Kimi platform (platform.kimi.ai), under API keys.";
            case LOCAL -> "";
        };
    }

    /** Shell commands that create the file without the key showing on screen or in shell history. */
    public static String howToCreate(Path file) {
        Path folder = file.toAbsolutePath().getParent();
        return "Create it in a terminal. The key is typed hidden and stays out of your shell history:\n\n"
                + "  mkdir -p -m 700 '" + folder + "'\n"
                + "  ( umask 077; read -rsp 'API key: ' k; echo; printf '%s' \"$k\" > '" + file.toAbsolutePath() + "' )";
    }
}
