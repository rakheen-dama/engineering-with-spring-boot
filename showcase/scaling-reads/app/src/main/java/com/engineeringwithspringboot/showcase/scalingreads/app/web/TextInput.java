package com.engineeringwithspringboot.showcase.scalingreads.app.web;

import org.springframework.stereotype.Component;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.deser.std.StdScalarDeserializer;
import tools.jackson.databind.exc.InvalidFormatException;
import tools.jackson.databind.module.SimpleModule;

/**
 * How every text field of a JSON body is read: a string as it was sent. A number isn't turned into text. Refused are
 * characters that can't be stored as they are (NUL, half of a surrogate pair) and those that turn the text after them
 * around on everybody's screen. {@link ApiErrors} answers with a 400 naming the field.
 */
@Component
class TextInput extends SimpleModule {

    static final String NUL = "must not contain a NUL character";
    private static final String HALF = "must not contain half a character";
    private static final String TURNED = "must not contain characters that turn the text around";

    /** What is wrong with this text, or null. */
    static String problem(String text) {
        if (text.indexOf('\0') >= 0) {
            return NUL;
        }
        if (text.codePoints().anyMatch(c -> c >= Character.MIN_SURROGATE && c <= Character.MAX_SURROGATE)) {
            return HALF;                                 // codePoints() joins whole pairs
        }
        if (text.codePoints().anyMatch(c -> c >= 0x202A && c <= 0x202E || c >= 0x2066 && c <= 0x2069)) {
            return TURNED;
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
