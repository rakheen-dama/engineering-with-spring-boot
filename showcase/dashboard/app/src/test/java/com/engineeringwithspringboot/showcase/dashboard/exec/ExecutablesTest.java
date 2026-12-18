package com.engineeringwithspringboot.showcase.dashboard.exec;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.engineeringwithspringboot.showcase.dashboard.ApiException;
import com.engineeringwithspringboot.showcase.dashboard.DashboardProperties;
import com.engineeringwithspringboot.showcase.dashboard.FakeShowcase;
import java.io.File;
import java.nio.file.Files;
import java.util.List;
import org.junit.jupiter.api.Test;

class ExecutablesTest {

    private final FakeShowcase fake = FakeShowcase.create();

    private Executables withPrepend(String prepend) {
        var p = fake.properties();
        return new Executables(new DashboardProperties(p.root(), prepend, p.kubeContext(), p.localEntry(),
                p.k3dGateway(), p.healthPath(), p.outputCap(), p.history(), p.stateCache(), p.statsInterval(),
                p.killGrace(), p.timeouts()));
    }

    /** A directory named like a tool is not the tool: has() and resolve() agree. */
    @Test
    void aDirectoryNamedK3dIsNotK3d() throws Exception {
        var dir = Files.createDirectories(fake.base.resolve("tools"));
        Files.createDirectories(dir.resolve("k3d-only-a-dir").resolveSibling("k3dtool"));
        var executables = withPrepend(dir.toString());

        assertThat(executables.has("k3dtool")).isFalse();
        assertThatThrownBy(() -> executables.resolve("k3dtool")).isInstanceOf(ApiException.class);
    }

    /** Empty and relative entries would make a child search its working directory: they are not passed on. */
    @Test
    void theChildPathHasOnlyAbsoluteFolders() {
        var executables = withPrepend(fake.bin + File.pathSeparator + File.pathSeparator + "relative/bin");
        var entries = List.of(executables.pathValue().split(File.pathSeparator, -1));

        assertThat(entries).first().isEqualTo(fake.bin.toString());
        assertThat(entries).allSatisfy(e -> assertThat(e).isNotBlank().startsWith("/"));
        assertThat(entries).doesNotContain("relative/bin");
    }
}
