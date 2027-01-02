package com.engineeringwithspringboot.showcase.instagram.processing.support;

import com.github.dockerjava.api.DockerClient;
import com.github.dockerjava.api.command.CreateContainerCmd;
import com.github.dockerjava.api.model.ExposedPort;
import com.github.dockerjava.api.model.PortBinding;
import com.github.dockerjava.api.model.Ports;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Consumer;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.GenericContainer;

/** What every container of the tests gets, and how they are broken. */
public final class Containers {

    private Containers() {
    }

    /** For {@code withCreateContainerCmdModifier}: this much memory, and one CPU. */
    public static Consumer<CreateContainerCmd> limits(int megabytes) {
        return cmd -> cmd.getHostConfig().withMemory(megabytes * 1024L * 1024L).withNanoCPUs(1_000_000_000L);
    }

    /** The same, on a port that it keeps: one that Docker chooses changes when it is killed and started again. */
    public static Consumer<CreateContainerCmd> limits(int megabytes, int port, int inside) {
        return limits(megabytes).andThen(cmd -> cmd.getHostConfig().withPortBindings(
                new PortBinding(Ports.Binding.bindIpAndPort("127.0.0.1", port), new ExposedPort(inside))));
    }

    /** It stands still: connections stay open, and nobody answers. */
    public static void pause(GenericContainer<?> container) {
        docker().pauseContainerCmd(container.getContainerId()).exec();
    }

    public static void goOn(GenericContainer<?> container) {
        docker().unpauseContainerCmd(container.getContainerId()).exec();
    }

    /** SIGKILL. */
    public static void kill(GenericContainer<?> container) {
        docker().killContainerCmd(container.getContainerId()).exec();
    }

    public static void start(GenericContainer<?> container) {
        docker().startContainerCmd(container.getContainerId()).exec();
    }

    /** Below the range that the system gives out by itself (from 32,768 on Linux, later on a Mac): from there, somebody else may get it before the container does. */
    public static int freePort() {
        while (true) {
            int port = ThreadLocalRandom.current().nextInt(20_000, 31_000);
            try (var socket = new ServerSocket(port, 1, InetAddress.getLoopbackAddress())) {
                return socket.getLocalPort();
            } catch (IOException e) {
                // taken: another one
            }
        }
    }

    private static DockerClient docker() {
        return DockerClientFactory.instance().client();
    }
}
