package com.lab.leavebot;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.stereotype.Component;

/**
 * Loads every .txt file from src/main/resources/docs at startup.
 * No vector database yet: when "use documents" is ON, ALL text is pasted into the prompt.
 */
@Component
public class DocumentStore {

    private final List<String> fileNames = new ArrayList<>();
    private final String allText;

    public DocumentStore() throws IOException {
        Resource[] files = new PathMatchingResourcePatternResolver().getResources("classpath:docs/*.txt");
        Arrays.sort(files, Comparator.comparing(r -> String.valueOf(r.getFilename())));

        StringBuilder sb = new StringBuilder();
        for (Resource file : files) {
            fileNames.add(file.getFilename());
            sb.append("=== ").append(file.getFilename()).append(" ===\n");
            try (InputStream in = file.getInputStream()) {
                sb.append(new String(in.readAllBytes(), StandardCharsets.UTF_8));
            }
            sb.append("\n\n");
        }
        allText = sb.toString();
        System.out.println("[DOCS] loaded " + fileNames.size() + " files, " + allText.length() + " characters");
    }

    public String allText() {
        return allText;
    }

    public List<String> fileNames() {
        return fileNames;
    }
}
