package com.aiengineeringlab.api.service;

import com.aiengineeringlab.api.configuration.EmbeddingProperties;
import com.aiengineeringlab.api.domain.BatchIngestionResult;
import com.aiengineeringlab.api.domain.NewDocument;
import com.aiengineeringlab.api.domain.StoredDocument;
import com.aiengineeringlab.api.exception.DocumentNotFoundException;
import com.aiengineeringlab.api.exception.EmbeddingProviderException;
import com.aiengineeringlab.api.exception.InvalidRequestException;
import com.aiengineeringlab.api.exception.VectorStoreUnavailableException;
import com.aiengineeringlab.api.repository.DocumentRepository;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;

/**
 * Stores text + metadata + vector in pgvector.
 * <p>
 * Developer note: notice that we never call the embedding model here. Spring AI's
 * {@link VectorStore#add} receives plain text, calls the configured {@code EmbeddingModel} itself,
 * and then writes text, metadata and vector in one INSERT. pgvector never sees "meaning" - it only
 * stores arrays of floats and measures distances between them.
 */
@Service
public class DocumentIngestionService {

    private static final Logger log = LoggerFactory.getLogger(DocumentIngestionService.class);

    private final VectorStore vectorStore;
    private final DocumentRepository documentRepository;
    private final EmbeddingProperties embeddingProperties;
    private final Counter ingestedDocuments;

    public DocumentIngestionService(VectorStore vectorStore, DocumentRepository documentRepository,
            EmbeddingProperties embeddingProperties, MeterRegistry meterRegistry) {
        this.vectorStore = vectorStore;
        this.documentRepository = documentRepository;
        this.embeddingProperties = embeddingProperties;
        this.ingestedDocuments = Counter.builder("lab.documents.ingested")
                .description("Documents embedded and stored in the vector store")
                .register(meterRegistry);
    }

    /**
     * Embeds and stores one document, then reads it back from PostgreSQL.
     * <p>
     * Duplicate requests: if the id already exists, PgVectorStore's
     * {@code INSERT ... ON CONFLICT (id) DO UPDATE} overwrites the row instead of adding a second one,
     * so sending the same request twice leaves exactly one row (idempotent upsert, protected by the primary key).
     */
    public StoredDocument ingest(NewDocument newDocument) {
        Document document = toSpringAiDocument(newDocument);
        store(List.of(document));
        // Read back from PostgreSQL: proves the row exists and returns the database's created_at and vector size.
        return findById(document.getId(), false);
    }

    /**
     * Embeds and stores many documents. Spring AI sends all texts to the embedding model in batches
     * (fewer model calls than one per document) and then upserts the rows.
     */
    public BatchIngestionResult ingestAll(List<NewDocument> newDocuments) {
        // Convert and validate every document first, so a bad one fails the request before anything is embedded.
        List<Document> documents = new ArrayList<>();
        for (NewDocument newDocument : newDocuments) {
            documents.add(toSpringAiDocument(newDocument));
        }

        store(documents);

        List<String> storedIds = new ArrayList<>();
        for (Document document : documents) {
            storedIds.add(document.getId());
        }
        return new BatchIngestionResult(documents.size(), storedIds,
                embeddingProperties.model(), embeddingProperties.dimensions());
    }

    public StoredDocument findById(String id, boolean includeEmbedding) {
        try {
            return documentRepository.findById(id, includeEmbedding).orElseThrow(() -> new DocumentNotFoundException(id));
        }
        catch (DataAccessException ex) {
            throw new VectorStoreUnavailableException("Could not read document", ex);
        }
    }

    private void store(List<Document> documents) {
        long start = System.nanoTime();
        try {
            vectorStore.add(documents);
        }
        catch (DataAccessException ex) {
            throw new VectorStoreUnavailableException("Could not write documents to the vector store", ex);
        }
        catch (RuntimeException ex) {
            // VectorStore.add() first embeds, then writes. Database errors surface as DataAccessException
            // (handled above), so anything else here comes from the embedding step.
            throw new EmbeddingProviderException("Could not embed documents", ex);
        }
        ingestedDocuments.increment(documents.size());

        long totalChars = 0;
        for (Document document : documents) {
            String text = document.getText();
            if (text != null) {
                totalChars += text.length();
            }
        }
        // Log counts and sizes only - never the text, it may contain personal data.
        log.info("Stored documents: count={} totalChars={} model={} latencyMs={}",
                documents.size(), totalChars, embeddingProperties.model(), (System.nanoTime() - start) / 1_000_000);
    }

    /** Converts our input type into Spring AI's {@link Document}, checking metadata and choosing an id. */
    private Document toSpringAiDocument(NewDocument newDocument) {
        Map<String, Object> metadata = newDocument.metadata();
        // Spring AI's Document constructor rejects null keys/values with an IllegalArgumentException, which the
        // generic handler would turn into a 500. Checking here first gives the client a clear 400 instead.
        for (Map.Entry<String, Object> entry : metadata.entrySet()) {
            if (entry.getKey() == null || entry.getValue() == null) {
                throw new InvalidRequestException("metadata keys and values must not be null");
            }
        }

        // No id from the client: generate one. A client-chosen id makes re-sending the same document an update.
        String id = newDocument.id();
        if (id == null) {
            id = UUID.randomUUID().toString();
        }

        return Document.builder().id(id).text(newDocument.text()).metadata(metadata).build();
    }
}
