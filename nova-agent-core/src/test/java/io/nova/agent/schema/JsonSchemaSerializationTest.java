package io.nova.agent.schema;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Verifies that {@link JsonSchema} serializes to valid JSON with Jackson — this is the wire
 * format handed to Spring AI's {@code FunctionToolCallback.inputSchema(String)}. A regression
 * here surfaces as {@code JsonParseException: Unrecognized token 'JsonSchema'} inside Spring AI.
 */
class JsonSchemaSerializationTest {

    record Address(String city, int zip) {}
    record Person(String name, int age, Optional<String> nickname,
                  List<Address> addresses, Map<String, String> tags) {}

    final ObjectMapper mapper = new ObjectMapper();
    final JsonSchemaGenerator gen = new JsonSchemaGenerator(mapper);

    @Test
    void jsonSchemaSerializesToRealJson() throws Exception {
        JsonSchema s = gen.generate(Person.class);
        String json = mapper.writeValueAsString(s);

        // Must start with an object marker, NOT the record's "JsonSchema[..." default toString.
        assertTrue(json.startsWith("{"), "expected JSON object, got: " + json);
        assertFalse(json.contains("JsonSchema["), "record default toString leaked into JSON");

        // Must round-trip through Jackson without errors.
        Map<?, ?> parsed = mapper.readValue(json, Map.class);
        assertEquals("object", parsed.get("type"));
        assertNotNull(parsed.get("properties"));
        assertTrue(((Map<?, ?>) parsed.get("properties")).containsKey("name"));
    }

    @Test
    void nullAndEmptyFieldsOmitted() throws Exception {
        JsonSchema s = gen.generate(String.class); // just {"type":"string"}
        String json = mapper.writeValueAsString(s);
        assertEquals("{\"type\":\"string\"}", json);
    }

    @Test
    void enumUsesJsonEnumKey() throws Exception {
        enum Color { RED, GREEN }
        JsonSchema s = gen.generate(Color.class);
        String json = mapper.writeValueAsString(s);
        assertTrue(json.contains("\"enum\""), "enum must serialize under the JSON 'enum' key, got: " + json);
        assertFalse(json.contains("enumValues"), "internal Java field name leaked: " + json);
    }

    @Test
    void nestedObjectSerializes() throws Exception {
        JsonSchema s = gen.generate(Person.class);
        String json = mapper.writeValueAsString(s);
        // addresses: array<object> with city+zip properties
        Map<?, ?> parsed = mapper.readValue(json, Map.class);
        Map<?, ?> props = (Map<?, ?>) parsed.get("properties");
        Map<?, ?> addresses = (Map<?, ?>) props.get("addresses");
        assertEquals("array", addresses.get("type"));
        Map<?, ?> items = (Map<?, ?>) addresses.get("items");
        assertEquals("object", items.get("type"));
        assertTrue(((Map<?, ?>) items.get("properties")).containsKey("city"));
    }
}
