import java.io.ByteArrayOutputStream
import java.io.File
import javax.inject.Inject
import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.TaskAction
import org.gradle.process.ExecOperations

/**
 * Runs `npm <args>` in an app's ui/ directory with a Node that is known to be new enough.
 *
 * Which Node: the `showcase.nodeDir` Gradle property, else `SHOWCASE_NODE_HOME` / `NODE_HOME` (a directory holding
 * bin/node), else nvm's install of the version in ui/.nvmrc, else whatever `node` is on PATH. Whichever it is, its
 * version is checked against the `>=x.y.z` in package.json's engines.node before npm runs, so an old Node fails with
 * a clear message instead of an obscure Vite error. Inputs and outputs are declared by the plugin that registers it.
 */
abstract class NodeTask @Inject constructor(private val exec: ExecOperations) : DefaultTask() {

    @get:Internal
    abstract val workingDir: DirectoryProperty

    @get:Input
    abstract val npmArgs: ListProperty<String>

    /** Where node and npm are (a bin directory), or empty for PATH. */
    @get:Input
    abstract val nodeBin: Property<String>

    @TaskAction
    fun run() {
        val dir = workingDir.get().asFile
        val bin = nodeBin.get()
        val node = if (bin.isEmpty()) "node" else File(bin, "node").absolutePath
        val npm = if (bin.isEmpty()) "npm" else File(bin, "npm").absolutePath
        val path = if (bin.isEmpty()) System.getenv("PATH") else bin + File.pathSeparator + System.getenv("PATH")

        val out = ByteArrayOutputStream()
        val version = try {
            exec.exec {
                commandLine(node, "--version")
                standardOutput = out
                environment("PATH", path)
            }
            out.toString().trim().removePrefix("v")
        } catch (e: Exception) {
            throw GradleException("No Node found ($node). Install the version in ${dir}/.nvmrc, or point " +
                    "-Pshowcase.nodeDir (or SHOWCASE_NODE_HOME) at a directory whose bin/ holds node.", e)
        }
        val minimum = minimumNode(File(dir, "package.json"))
        if (minimum != null && compare(version, minimum) < 0) {
            throw GradleException("Node $version ($node) is older than $minimum, which ${dir.name}/package.json " +
                    "requires. Install the version in ${dir.name}/.nvmrc (nvm install), or set -Pshowcase.nodeDir " +
                    "/ SHOWCASE_NODE_HOME to a newer Node.")
        }
        exec.exec {
            workingDir(dir)
            commandLine(listOf(npm) + npmArgs.get())
            environment("PATH", path)
        }
    }

    private fun minimumNode(packageJson: File): String? {
        if (!packageJson.isFile) return null
        val engines = Regex("\"node\"\\s*:\\s*\">=\\s*([0-9]+(\\.[0-9]+){0,2})").find(packageJson.readText())
        return engines?.groupValues?.get(1)
    }

    private fun compare(a: String, b: String): Int {
        val x = a.split('.').map { it.takeWhile(Char::isDigit).toIntOrNull() ?: 0 }
        val y = b.split('.').map { it.takeWhile(Char::isDigit).toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(x.size, y.size)) {
            val c = (x.getOrElse(i) { 0 }).compareTo(y.getOrElse(i) { 0 })
            if (c != 0) return c
        }
        return 0
    }
}
