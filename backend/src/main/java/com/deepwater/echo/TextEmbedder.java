package com.deepwater.echo;

import java.util.List;

/**
 * The embedding model behind Echo's grammar vector search (ADR-0003 §6). Algorithm code only sees this port; it never
 * builds a request, reads a key or names a provider. Only course text and a learner's query for one search go out.
 */
public interface TextEmbedder {
    /** No model configured: every search uses the keyword match. */
    TextEmbedder OFF = new TextEmbedder() {
        @Override
        public boolean available() {
            return false;
        }

        @Override
        public String model() {
            return "off";
        }

        @Override
        public List<float[]> embed(List<String> texts) {
            throw new IllegalStateException("No embedding model is configured.");
        }
    };

    boolean available();

    /** Stored with every vector, so a model change re-embeds instead of mixing vectors. */
    String model();

    /** One vector per text, in order, all of the same dimension. */
    List<float[]> embed(List<String> texts);
}
