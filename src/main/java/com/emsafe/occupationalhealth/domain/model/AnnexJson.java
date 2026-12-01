package com.emsafe.occupationalhealth.domain.model;

import com.emsafe.occupationalhealth.domain.model.ReportAiAnnex.AnnexFinding;
import com.emsafe.occupationalhealth.domain.model.ReportAiAnnex.AnnexRecommendation;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;

import java.util.ArrayList;
import java.util.List;

/**
 * Hallazgos y recomendaciones del anexo de IA, guardados como JSON en una columna TEXT.
 *
 * <p>Una lista JSON y no dos tablas hijas: el anexo se escribe una vez y se lee entero, nunca se
 * consulta por hallazgo, y así sigue siendo una sola fila inmutable.</p>
 */
final class AnnexJson {

    private static final ObjectMapper JSON = new ObjectMapper();

    private AnnexJson() {
    }

    private static String write(Object value) {
        try {
            return JSON.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Could not serialize the AI annex", e);
        }
    }

    private static <T> List<T> read(String json, TypeReference<List<T>> type) {
        if (json == null || json.isBlank()) return new ArrayList<>();
        try {
            return new ArrayList<>(JSON.readValue(json, type));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Could not read the AI annex", e);
        }
    }

    @Converter
    static final class FindingsConverter implements AttributeConverter<List<AnnexFinding>, String> {
        @Override
        public String convertToDatabaseColumn(List<AnnexFinding> value) {
            return write(value == null ? List.of() : value);
        }

        @Override
        public List<AnnexFinding> convertToEntityAttribute(String json) {
            return read(json, new TypeReference<>() { });
        }
    }

    @Converter
    static final class RecommendationsConverter implements AttributeConverter<List<AnnexRecommendation>, String> {
        @Override
        public String convertToDatabaseColumn(List<AnnexRecommendation> value) {
            return write(value == null ? List.of() : value);
        }

        @Override
        public List<AnnexRecommendation> convertToEntityAttribute(String json) {
            return read(json, new TypeReference<>() { });
        }
    }
}
