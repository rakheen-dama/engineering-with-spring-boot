package com.engineeringwithspringboot.showcase.dashboard.exec;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.engineeringwithspringboot.showcase.dashboard.ApiException;
import com.engineeringwithspringboot.showcase.dashboard.FakeShowcase;
import com.engineeringwithspringboot.showcase.dashboard.catalog.Catalog;
import com.engineeringwithspringboot.showcase.dashboard.catalog.ShowcaseRoot;
import java.nio.file.Files;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

/** The allow-list: exactly these argv arrays, and nothing for an id, a path or a script that doesn't qualify. */
class CommandsTest {

    private final FakeShowcase fake = FakeShowcase.create();
    private final Commands commands = commands(fake);

    static Commands commands(FakeShowcase fake) {
        var properties = fake.properties();
        var root = new ShowcaseRoot(properties);
        return new Commands(root, new Catalog(root), new Executables(properties), properties);
    }

    @Test
    void eachVerbAndEnvironmentIsOneFixedArgv() {
        assertThat(commands.app("webhooks", Env.LOCAL, Commands.Verb.UP, false, false).display())
                .containsExactly("showcase/webhooks/run.sh", "up", "--no-build");
        assertThat(commands.app("webhooks", Env.LOCAL, Commands.Verb.UP, true, true).display())
                .containsExactly("showcase/webhooks/run.sh", "up", "--replace");
        assertThat(commands.app("webhooks", Env.K3D, Commands.Verb.UP, true, false).display())
                .containsExactly("showcase/webhooks/deploy/k3d.sh", "up", "--replace", "--no-build");
        assertThat(commands.app("webhooks", Env.K3D, Commands.Verb.DOWN, true, false).display())
                .containsExactly("showcase/webhooks/deploy/k3d.sh", "down");
        assertThat(commands.app("webhooks", Env.LOCAL, Commands.Verb.RESET, false, false).display())
                .containsExactly("showcase/webhooks/run.sh", "reset");
        assertThat(commands.platform(true).display()).containsExactly("showcase/k3d/platform.sh", "up");
        assertThat(commands.platform(false).display()).containsExactly("showcase/k3d/platform.sh", "down");
    }

    @Test
    void scriptsRunByAbsolutePathInTheirOwnFolder() {
        var up = commands.app("webhooks", Env.K3D, Commands.Verb.UP, false, true);
        assertThat(up.argv().getFirst()).isEqualTo(fake.repo.resolve("showcase/webhooks/deploy/k3d.sh").toString());
        assertThat(up.cwd()).isEqualTo(fake.repo.resolve("showcase/webhooks/deploy"));
    }

    @Test
    void toolsAreResolvedToAbsolutePathsAndKubernetesCommandsNameTheContext() {
        var helm = commands.helmList();
        assertThat(helm.argv().getFirst()).isEqualTo(fake.bin.resolve("helm").toString());
        assertThat(helm.argv()).containsSequence("--kube-context", "k3d-showcase");
        for (var kubectl : List.of(commands.pods("webhooks"), commands.topPods("webhooks"),
                commands.followLogs("webhooks", Env.K3D, "gateway"), commands.cleanupLogs("webhooks", Env.K3D))) {
            assertThat(kubectl.argv()).containsSequence(fake.bin.resolve("kubectl").toString(), "--context", "k3d-showcase");
        }
    }

    @Test
    void anIdOutsideTheCatalogueIsRefused() {
        for (var id : new String[] {"nope", "../etc", "webhooks/../other", "WEBHOOKS", "", "a;b"}) {
            assertThatThrownBy(() -> commands.app(id, Env.LOCAL, Commands.Verb.UP, false, false))
                    .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.status()).isEqualTo(HttpStatus.NOT_FOUND));
        }
        assertThatThrownBy(() -> commands.composePs("nope")).isInstanceOf(ApiException.class);
    }

    @Test
    void anAppWithoutTheScriptCantRunThere() {
        assertThatThrownBy(() -> commands.app("planned", Env.LOCAL, Commands.Verb.UP, false, false))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.status()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT));
        assertThatThrownBy(() -> commands.app("other", Env.K3D, Commands.Verb.UP, false, false))
                .isInstanceOf(ApiException.class);
        assertThat(commands.script("planned", Env.LOCAL)).isEmpty();
    }

    @Test
    void aScriptThatLeadsOutOfItsFolderIsNeverRun() {
        assertThat(Files.isSymbolicLink(fake.repo.resolve("showcase/escape/run.sh"))).isTrue();
        assertThat(commands.script("escape", Env.LOCAL)).isEmpty();
        assertThatThrownBy(() -> commands.app("escape", Env.LOCAL, Commands.Verb.UP, false, false))
                .isInstanceOf(ApiException.class);
    }

    @Test
    void aScriptThatIsNotExecutableIsNotRun() throws Exception {
        Files.setPosixFilePermissions(fake.repo.resolve("showcase/other/run.sh"), PosixFilePermissions.fromString("rw-r--r--"));
        assertThat(commands.script("other", Env.LOCAL)).isEmpty();
    }

    @Test
    void aServiceNameForTheLogTailMustBeAName() {
        assertThat(commands.followLogs("webhooks", Env.LOCAL, "gateway").display()).last().isEqualTo("gateway");
        assertThatThrownBy(() -> commands.followLogs("webhooks", Env.LOCAL, "--since=1h"))
                .isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> commands.followLogs("webhooks", Env.LOCAL, "a b")).isInstanceOf(ApiException.class);
    }

    @Test
    void containerIdsForInspectMustBeIds() {
        assertThat(commands.inspect(List.of("aaaaaaaaaaaa")).display()).containsExactly("docker", "inspect", "aaaaaaaaaaaa");
        assertThatThrownBy(() -> commands.inspect(List.of("--format={{.Config.Env}}")))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aMissingToolIsNamed() {
        var properties = fake.properties();
        var noTools = new Executables(new com.engineeringwithspringboot.showcase.dashboard.DashboardProperties(
                properties.root(), "", properties.kubeContext(), properties.localEntry(), properties.k3dGateway(),
                properties.healthPath(), properties.outputCap(), properties.history(), properties.stateCache(),
                properties.statsInterval(), properties.killGrace(), properties.timeouts()));
        assertThat(noTools.has("definitely-not-a-tool-on-this-path")).isFalse();
        assertThatThrownBy(() -> noTools.resolve("definitely-not-a-tool-on-this-path"))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getMessage()).contains("not installed"));
    }
}
