package com.omerniv.webhookdelivery.entities;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Converts JSON to and from the text that the database driver exchanges. */
@Converter
class JsonNodeConverter implements AttributeConverter<JsonNode, String> {

    private final JsonMapper jsonMapper;

    /** Spring passes in the application's mapper, because a default one would round decimals when reading. */
    JsonNodeConverter(JsonMapper jsonMapper) {
        this.jsonMapper = jsonMapper;
    }

    @Override
    public String convertToDatabaseColumn(JsonNode json) {
        return json == null ? null : json.toString();
    }

    @Override
    public JsonNode convertToEntityAttribute(String text) {
        return text == null ? null : jsonMapper.readTree(text);
    }
}
