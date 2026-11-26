package com.evaluator.ai;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Loads prompt templates from {@code src/main/resources/prompts/*.txt} and fills in
 * {@code {{placeholders}}}. Keeping prompts in text files means they can be read and
 * improved without touching Java code.
 */
public class PromptLoader {

    private final Map<String, String> cache = new ConcurrentHashMap<>();

    /** The raw template, e.g. {@code load("transcription")} reads prompts/transcription.txt. */
    public String load(String name) {
        return cache.computeIfAbsent(name, PromptLoader::read);
    }

    /** The template with every {@code {{key}}} replaced by its value. */
    public String fill(String name, Map<String, String> values) {
        String text = load(name);
        for (Map.Entry<String, String> e : values.entrySet()) {
            text = text.replace("{{" + e.getKey() + "}}", e.getValue() == null ? "" : e.getValue());
        }
        return text;
    }

    private static String read(String name) {
        String path = "/prompts/" + name + ".txt";
        try (InputStream in = PromptLoader.class.getResourceAsStream(path)) {
            if (in == null) {
                throw new IllegalStateException("Prompt file missing: " + path);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException("Could not read " + path, e);
        }
    }
}
