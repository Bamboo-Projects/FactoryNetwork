package dev.devpanda.factorynetwork.client;

import dev.devpanda.factorynetwork.util.Texts;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.devpanda.factorynetwork.lang.Project;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

/** Validates a browser draft before it reaches either client state or the wire. */
public final class EditorProtocol {
    public static final int MAX_FILE = 64 * 1024;
    public static final int MAX_PROJECT_BYTES = 256 * 1024;
    public static final int MAX_FILES = 128;

    private EditorProtocol() {}

    public static Project readProject(JsonObject files, Project current, Map<String, String> locks) {
        if (files.isEmpty() || files.size() > MAX_FILES) {
            throw new IllegalArgumentException(Texts.of("msg.factorynetwork.editor_protocol.project_needs_between_1_128_files"));
        }
        Map<String, String> next = new HashMap<>();
        int bytes = 0;
        for (Map.Entry<String, JsonElement> entry : files.entrySet()) {
            String name = entry.getKey();
            if (!Project.isValidName(name)) {
                throw new IllegalArgumentException(Texts.of("msg.factorynetwork.editor_protocol.invalid_file_name", name));
            }
            JsonElement value = entry.getValue();
            if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()) {
                throw new IllegalArgumentException(Texts.of("msg.factorynetwork.editor_protocol.file_content_must_text",
                        name));
            }
            String source = value.getAsString();
            if (source.length() > MAX_FILE) {
                throw new IllegalArgumentException(Texts.of("msg.factorynetwork.editor_protocol.file_too_long", name));
            }
            bytes += name.getBytes(StandardCharsets.UTF_8).length
                    + source.getBytes(StandardCharsets.UTF_8).length;
            if (bytes > MAX_PROJECT_BYTES) {
                throw new IllegalArgumentException(Texts.of("msg.factorynetwork.editor_protocol.draft_exceeds_256_kib"));
            }
            next.put(name, source);
        }
        for (Map.Entry<String, String> lock : locks.entrySet()) {
            if (!java.util.Objects.equals(current.files().get(lock.getKey()), next.get(lock.getKey()))) {
                throw new IllegalArgumentException(Texts.of("msg.factorynetwork.controller_block_entity.being_edited_by",
                        lock.getKey(), lock.getValue()));
            }
        }
        return new Project(next);
    }
}
