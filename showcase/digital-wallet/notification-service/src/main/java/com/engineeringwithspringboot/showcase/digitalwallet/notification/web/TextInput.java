package com.engineeringwithspringboot.showcase.digitalwallet.notification.web;

import org.springframework.stereotype.Component;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.deser.std.StdScalarDeserializer;
import tools.jackson.databind.exc.InvalidFormatException;
import tools.jackson.databind.module.SimpleModule;

/**
 * How every text field of a JSON body is read: a string as it was sent. A number isn't turned into text, and what Postgres
 * can't store as it is, or what would garble the page around it, is refused ({@link #problem}). {@link ApiErrors} answers
 * both with a 400 naming the field.
 */
@Component
class TextInput extends SimpleModule {

    /** What is wrong with a text, or null. */
    static String problem(String text) {
        if (text.indexOf('\0') >= 0) {
            return "must not contain a NUL character";
        }
        if (text.codePoints().anyMatch(c -> c >= Character.MIN_SURROGATE && c <= Character.MAX_SURROGATE)) {
            return "must not contain half a character";
        }
        // Embeddings, overrides and isolates: one left open turns around whatever the page shows after it, a handle say.
        if (text.codePoints().anyMatch(c -> c >= 0x202A && c <= 0x202E || c >= 0x2066 && c <= 0x2069)) {
            return "must not contain characters that change the direction of the text";
        }
        return null;
    }

    TextInput() {
        super("text-input");
        addDeserializer(String.class, new Text());
    }

    private static final class Text extends StdScalarDeserializer<String> {

        Text() {
            super(String.class);
        }

        @Override
        public String deserialize(JsonParser parser, DeserializationContext context) {
            if (parser.currentToken() != JsonToken.VALUE_STRING) {
                return (String) context.handleUnexpectedToken(String.class, parser);
            }
            var text = parser.getString();
            var problem = problem(text);
            if (problem != null) {
                throw InvalidFormatException.from(parser, problem, text, String.class);
            }
            return text;
        }
    }
}
