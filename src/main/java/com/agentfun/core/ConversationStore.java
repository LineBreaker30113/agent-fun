package com.agentfun.core;

import com.agentfun.api.ChatEntry;
import com.agentfun.api.Provider;
import com.agentfun.api.RecordedEvent;
import com.agentfun.api.Role;
import com.anthropic.core.ObjectMappers;
import com.anthropic.models.messages.MessageParam;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Saves each conversation as one JSON file, e.g. {@code 2026-11-28_031502-4f2a.json}: its chat,
 * the full model history, and the recorded listener calls (events).
 *
 * <p>Folder: {@code ~/.local/share/agent-fun/conversations}, or {@code $AGENT_FUN_DATA_DIR}.
 * The folder is readable only by you (700) and so is every file (600), because conversations
 * can hold anything you or a tool put in them. A store without a folder keeps everything in
 * memory (tests, the preview).
 */
final class ConversationStore {

    private static final int FORMAT_VERSION = 1;
    private static final ObjectMapper JSON = ObjectMappers.jsonMapper();
    private static final DateTimeFormatter ID_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd_HHmmss");

    private final Path folder;  // null: memory only

    ConversationStore(Path folder) {
        this.folder = folder;
    }

    static Path defaultFolder() {
        String override = System.getenv("AGENT_FUN_DATA_DIR");
        if (override != null && !override.isBlank()) {
            return Path.of(override);
        }
        return Path.of(System.getProperty("user.home"), ".local", "share", "agent-fun", "conversations");
    }

    static String newId() {
        byte[] random = new byte[2];
        ThreadLocalRandom.current().nextBytes(random);
        return LocalDateTime.now().format(ID_TIME) + "-" + HexFormat.of().formatHex(random);
    }

    /** Every saved conversation. A file that can't be read is reported on stderr and left alone. */
    List<Conversation> loadAll() {
        List<Conversation> loaded = new ArrayList<>();
        if (folder == null || !Files.isDirectory(folder)) {
            return loaded;
        }
        try (DirectoryStream<Path> files = Files.newDirectoryStream(folder, "*.json")) {
            for (Path file : files) {
                try {
                    loaded.add(read(file));
                } catch (Exception e) {
                    System.err.println("Skipped conversation file " + file + ": " + e.getMessage());
                }
            }
        } catch (IOException e) {
            System.err.println("Couldn't read the conversations folder " + folder + ": " + e.getMessage());
        }
        return loaded;
    }

    void save(Conversation conversation) throws IOException {
        if (folder == null) {
            return;
        }
        createPrivateFolder();
        ObjectNode root = JSON.createObjectNode();
        root.put("version", FORMAT_VERSION);
        root.put("id", conversation.id);
        root.put("title", conversation.title);
        root.put("provider", conversation.provider.name());
        root.put("model", conversation.model);
        root.put("created", conversation.created.toString());
        root.put("updated", conversation.updated.toString());
        ArrayNode transcript = root.putArray("transcript");
        for (ChatEntry entry : conversation.transcript) {
            transcript.addObject()
                    .put("speaker", entry.speaker().name())
                    .put("text", entry.text())
                    .put("outcome", entry.outcome())
                    .put("time", entry.time().toString());
        }
        ArrayNode history = root.putArray("history");
        for (MessageParam message : conversation.history) {
            history.add(JSON.valueToTree(message));
        }
        ArrayNode events = root.putArray("events");
        for (RecordedEvent event : conversation.events) {
            ObjectNode node = events.addObject()
                    .put("role", event.role().name())
                    .put("time", event.time().toString())
                    .put("hook", event.hook());
            ArrayNode values = node.putArray("values");
            event.values().forEach(values::add);
        }

        // Write to a private temporary file, then move it into place, so a crash never leaves half a file.
        Path target = file(conversation.id);
        Path temporary = folder.resolve(conversation.id + ".json.tmp");
        Files.deleteIfExists(temporary);
        createPrivateFile(temporary);
        Files.write(temporary, JSON.writerWithDefaultPrettyPrinter().writeValueAsBytes(root));
        Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    }

    void delete(String id) throws IOException {
        if (folder != null) {
            Files.deleteIfExists(file(id));
        }
    }

    private Path file(String id) {
        if (!id.matches("[A-Za-z0-9_-]+")) {
            throw new IllegalArgumentException("Bad conversation id: " + id);
        }
        return folder.resolve(id + ".json");
    }

    private static Conversation read(Path file) throws IOException {
        JsonNode root = JSON.readTree(file.toFile());
        Conversation conversation = new Conversation(
                root.path("id").asText(),
                root.path("title").asText(Conversation.DEFAULT_TITLE),
                Provider.valueOf(root.path("provider").asText()),
                root.path("model").asText(),
                Instant.parse(root.path("created").asText()),
                Instant.parse(root.path("updated").asText()));
        for (JsonNode entry : root.path("transcript")) {
            conversation.transcript.add(new ChatEntry(
                    ChatEntry.Speaker.valueOf(entry.path("speaker").asText()),
                    entry.path("text").asText(),
                    entry.path("outcome").asText(),
                    Instant.parse(entry.path("time").asText())));
        }
        for (JsonNode message : root.path("history")) {
            conversation.history.add(JSON.treeToValue(message, MessageParam.class));
        }
        for (JsonNode event : root.path("events")) {  // missing in files saved before events were kept
            List<String> values = new ArrayList<>();
            event.path("values").forEach(value -> values.add(value.asText()));
            conversation.events.add(new RecordedEvent(
                    Role.valueOf(event.path("role").asText()),
                    Instant.parse(event.path("time").asText()),
                    event.path("hook").asText(),
                    List.copyOf(values)));
        }
        return conversation;
    }

    private void createPrivateFolder() throws IOException {
        if (Files.isDirectory(folder)) {
            return;
        }
        try {
            Files.createDirectories(folder, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));
        } catch (UnsupportedOperationException e) {
            Files.createDirectories(folder);  // not POSIX (Windows)
        }
    }

    private static void createPrivateFile(Path file) throws IOException {
        try {
            Files.createFile(file, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
        } catch (UnsupportedOperationException e) {
            Files.createFile(file);  // not POSIX (Windows)
        } catch (FileAlreadyExistsException e) {
            // left over from a crash between create and move; it gets overwritten
        }
    }
}
