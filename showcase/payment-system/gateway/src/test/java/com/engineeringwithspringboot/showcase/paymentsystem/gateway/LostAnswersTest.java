package com.engineeringwithspringboot.showcase.paymentsystem.gateway;

import static java.nio.charset.StandardCharsets.US_ASCII;
import static org.assertj.core.api.Assertions.assertThat;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInboundHandlerAdapter;
import io.netty.channel.embedded.EmbeddedChannel;
import org.junit.jupiter.api.Test;

/** When a connection to Redis is ended, and when not. What it is for is in {@link SwappedAnswersTest}. */
class LostAnswersTest {

    /** Reads the first {@code reads} bytes and releases the buffer, as the client does. */
    private record Client(int reads) {
        EmbeddedChannel channel() {
            return new EmbeddedChannel(new LostAnswers(), new ChannelInboundHandlerAdapter() {
                @Override
                public void channelRead(ChannelHandlerContext ctx, Object message) {
                    var answers = (ByteBuf) message;
                    answers.skipBytes(reads);
                    answers.release();
                }

                @Override
                public void exceptionCaught(ChannelHandlerContext ctx, Throwable cause) {
                    // the client logs it and goes on
                }
            });
        }
    }

    private final ByteBuf answers = Unpooled.copiedBuffer("+OK\r\n", US_ASCII);

    @Test
    void whatWasReadIsFine() {
        var channel = new Client(5).channel();
        channel.writeInbound(answers);

        assertThat(channel.isOpen()).isTrue();
        assertThat(answers.refCnt()).isZero();
    }

    @Test
    void whatWasNotReadEndsTheConnection() {
        var channel = new Client(0).channel();
        channel.writeInbound(answers);

        assertThat(channel.isOpen()).isFalse();
        assertThat(answers.refCnt()).isZero();
    }

    /** The client drops a question for each, whether an answer went missing or not. */
    @Test
    void anExceptionEndsTheConnection() {
        var channel = new Client(5).channel();
        channel.pipeline().fireExceptionCaught(new OutOfMemoryError("no direct memory to read into"));

        assertThat(channel.isOpen()).isFalse();
    }
}
