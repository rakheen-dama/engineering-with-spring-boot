package com.engineeringwithspringboot.showcase.paymentsystem.reconciliation.web;

import org.springframework.stereotype.Component;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.deser.std.StdScalarDeserializer;
import tools.jackson.databind.exc.InvalidFormatException;
import tools.jackson.databind.module.SimpleModule;

/**
 * How every text field of a JSON body is read: a string as it was sent. A number isn't turned into text, and a NUL
 * character is refused, because Postgres can't store one. {@link ApiErrors} answers both with a 400 naming the field.
 */
@Component
class TextInput extends SimpleModule {

    static final String NUL = "must not contain a NUL character";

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
            if (text.indexOf('\0') >= 0) {
                throw InvalidFormatException.from(parser, NUL, text, String.class);
            }
            return text;
        }
    }
}
