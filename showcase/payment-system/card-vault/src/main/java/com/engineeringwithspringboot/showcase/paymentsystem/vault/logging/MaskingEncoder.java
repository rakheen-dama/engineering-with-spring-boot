package com.engineeringwithspringboot.showcase.paymentsystem.vault.logging;

import com.engineeringwithspringboot.showcase.paymentsystem.vault.cards.CardNumbers;
import ch.qos.logback.core.encoder.Encoder;
import ch.qos.logback.core.encoder.EncoderBase;
import java.nio.charset.StandardCharsets;

/** Whatever the encoder it wraps writes (JSON or plain text, stack traces included), without card numbers. */
final class MaskingEncoder<E> extends EncoderBase<E> {

    private final Encoder<E> encoder;

    MaskingEncoder(Encoder<E> encoder) {
        this.encoder = encoder;
    }

    @Override
    public byte[] encode(E event) {
        // Latin-1 maps every byte to one character and back, whatever the log's charset; digits are ASCII in all of them.
        var line = new String(encoder.encode(event), StandardCharsets.ISO_8859_1);
        return CardNumbers.mask(line).getBytes(StandardCharsets.ISO_8859_1);
    }

    @Override
    public byte[] headerBytes() {
        return encoder.headerBytes();
    }

    @Override
    public byte[] footerBytes() {
        return encoder.footerBytes();
    }
}
