package io.nova.agent.schema;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;
import java.util.Map;

/**
 * A JSON Schema document. Serialized by Jackson to the wire format that LLM tool-calling
 * expects; null / empty fields are omitted so the output stays compact.
 *
 * <p>{@code enumValues} maps to the {@code "enum"} JSON key (the Java identifier is
 * reserved). All other field names align with the JSON Schema spec.
 */
@JsonInclude(JsonInclude.Include.NON_EMPTY)
public record JsonSchema(
        String type,
        String format,
        @JsonProperty("enum") List<String> enumValues,
        String description,
        Map<String, JsonSchema> properties,
        List<String> required,
        JsonSchema items,
        JsonSchema additionalProperties
) {
    public static Builder object() { return new Builder("object"); }
    public static Builder of(String type) { return new Builder(type); }

    public static final class Builder {
        private String type, format, description;
        private List<String> enumValues = List.of();
        private Map<String, JsonSchema> properties = Map.of();
        private List<String> required = List.of();
        private JsonSchema items, additionalProperties;

        Builder(String type) { this.type = type; }
        public Builder format(String f) { this.format = f; return this; }
        public Builder description(String d) { this.description = d; return this; }
        public Builder enumValues(List<String> e) { this.enumValues = e; return this; }
        public Builder properties(Map<String, JsonSchema> p) { this.properties = p; return this; }
        public Builder required(List<String> r) { this.required = r; return this; }
        public Builder items(JsonSchema i) { this.items = i; return this; }
        public Builder additionalProperties(JsonSchema a) { this.additionalProperties = a; return this; }
        public JsonSchema build() {
            return new JsonSchema(type, format, enumValues, description, properties, required, items, additionalProperties);
        }
    }
}
