package io.nova.agent.schema;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

class JsonSchemaGeneratorTest {

    record Address(String city, int zip) {}
    record Person(String name, int age, Optional<String> nickname, List<Address> addresses,
                  Map<String, String> tags, Color color, LocalDate birthday) {}
    enum Color { RED, GREEN }

    final JsonSchemaGenerator gen = new JsonSchemaGenerator(new ObjectMapper());

    @Test
    void primitivesAndStrings() {
        assertEquals("string", gen.generate(String.class).type());
        assertEquals("integer", gen.generate(int.class).type());
        assertEquals("number", gen.generate(double.class).type());
        assertEquals("boolean", gen.generate(boolean.class).type());
    }

    @Test
    void enumBecomesStringEnum() {
        JsonSchema s = gen.generate(Color.class);
        assertEquals("string", s.type());
        assertArrayEquals(new String[]{"RED", "GREEN"}, s.enumValues().toArray());
    }

    @Test
    void dateFormats() {
        assertEquals("date", gen.generate(LocalDate.class).format());
        assertEquals("date-time", gen.generate(java.time.Instant.class).format());
    }

    @Test
    void recordBecomesObjectWithRequiredProps() {
        JsonSchema s = gen.generate(Address.class);
        assertEquals("object", s.type());
        assertTrue(s.properties().containsKey("city"));
        assertTrue(s.required().contains("city"));
        assertTrue(s.required().contains("zip"));
    }

    @Test
    void optionalIsNotRequired() {
        JsonSchema s = gen.generate(Person.class);
        assertTrue(s.required().contains("name"));
        assertFalse(s.required().contains("nickname"));
        assertEquals("array", s.properties().get("addresses").type());
        assertEquals("string", s.properties().get("color").type());
        assertEquals("date", s.properties().get("birthday").format());
    }

    @Test
    void mapOfStringBecomesAdditionalProperties() {
        JsonSchema s = gen.generate(Person.class);
        JsonSchema tags = s.properties().get("tags");
        assertEquals("object", tags.type());
        assertEquals("string", tags.additionalProperties().type());
    }

    @Test
    void unsupportedTypeThrows() {
        assertThrows(UnsupportedTypeException.class, () -> gen.generate(Object.class));
        assertThrows(UnsupportedTypeException.class, () -> gen.generate(Thread.class));
    }
}
