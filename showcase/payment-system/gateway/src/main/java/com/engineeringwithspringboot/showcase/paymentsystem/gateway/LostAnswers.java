package com.engineeringwithspringboot.showcase.paymentsystem.gateway;

import io.lettuce.core.protocol.CommandHandler;
import io.lettuce.core.resource.NettyCustomizer;
import io.netty.buffer.ByteBuf;
import io.netty.channel.Channel;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInboundHandlerAdapter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Ends a connection to Redis on which answers were lost. Redis answers in the order it was asked and doesn't say what
 * the question was, so after a lost answer every later one would go to whoever asked before: somebody else's session, a
 * used nonce taken for a new one. The client (Lettuce 7.8) loses some when it has no memory left to copy them to, says so
 * at DEBUG only and goes on. It sits right before the client's own handler: what that left unread, or an exception that
 * makes it drop a question, ends the connection, and the client asks the open questions again on a new one.
 */
final class LostAnswers extends ChannelInboundHandlerAdapter {

    private static final Logger log = LoggerFactory.getLogger(LostAnswers.class);

    static NettyCustomizer endTheConnection() {
        return new NettyCustomizer() {
            @Override
            public void afterChannelInitialized(Channel channel) {
                var client = channel.pipeline().context(CommandHandler.class);
                channel.pipeline().addBefore(client.name(), "lostAnswers", new LostAnswers());
            }
        };
    }

    @Override
    public void channelRead(ChannelHandlerContext ctx, Object message) {
        var answers = (ByteBuf) message;
        answers.retain();                       // the client releases it, read or not
        try {
            ctx.fireChannelRead(answers);       // what the client throws goes to the client, not here
            if (answers.isReadable()) {
                end(ctx, answers.readableBytes() + " bytes of answers weren't read");
            }
        } finally {
            answers.release();
        }
    }

    @Override
    public void exceptionCaught(ChannelHandlerContext ctx, Throwable cause) {
        end(ctx, cause.toString());
        ctx.fireExceptionCaught(cause);
    }

    private static void end(ChannelHandlerContext ctx, String why) {
        log.warn("a connection to Redis is ended, its answers may not fit the questions: {}", why);
        ctx.close();
    }
}
