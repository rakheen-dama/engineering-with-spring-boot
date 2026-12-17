// Builds an app's React UI (ui/, Vite) and puts it in this service's jar under static/, so the entry point serves
// the UI and the API from one process and one URL. Apply it to the entry service only:
//   plugins { id("ewsb.spring-boot-module"); id("showcase.service"); id("showcase.ui") }
// The UI is expected at ../ui (next to the services). Override with showcaseUi { dir = file("...") }.
//
// Node: see NodeTask (the showcase.nodeDir property, SHOWCASE_NODE_HOME / NODE_HOME, nvm's install of
// ui/.nvmrc, then PATH), checked against package.json's engines.node. uiInstall reruns when the lockfile
// changes; uiBuild is cacheable and reruns only when the UI's sources or config change.

interface ShowcaseUiExtension {
    val dir: DirectoryProperty
}

val ui = extensions.create<ShowcaseUiExtension>("showcaseUi")
ui.dir.convention(layout.projectDirectory.dir("../ui"))

val nvmDir: Provider<String> = providers.environmentVariable("NVM_DIR")
    .orElse(providers.systemProperty("user.home").map { "$it/.nvm" })
val resolvedNodeBin: Provider<String> = providers.gradleProperty("showcase.nodeDir").map { "$it/bin" }
    .orElse(providers.environmentVariable("SHOWCASE_NODE_HOME").map { "$it/bin" })
    .orElse(providers.environmentVariable("NODE_HOME").map { "$it/bin" })
    .orElse(providers.fileContents(ui.dir.file(".nvmrc")).asText.zip(nvmDir) { raw, nvm ->
        val bin = java.io.File("$nvm/versions/node/v${raw.trim().removePrefix("v")}/bin")
        if (java.io.File(bin, "node").isFile) bin.absolutePath else ""
    })
    .orElse("")

val npmCi = tasks.register<NodeTask>("uiInstall") {
    description = "npm ci in the app's ui/ (from package-lock.json)."
    group = "build"
    workingDir = ui.dir
    npmArgs = listOf("ci", "--no-audit", "--no-fund")
    nodeBin = resolvedNodeBin
    inputs.files(ui.dir.file("package.json"), ui.dir.file("package-lock.json"), ui.dir.file(".nvmrc"))
        .withPathSensitivity(PathSensitivity.RELATIVE).withPropertyName("manifest")
    outputs.dir(ui.dir.dir("node_modules")).withPropertyName("nodeModules")
}

val uiBuild = tasks.register<NodeTask>("uiBuild") {
    description = "Type-checks and builds the app's ui/ with Vite into ui/dist."
    group = "build"
    dependsOn(npmCi)
    workingDir = ui.dir
    npmArgs = listOf("run", "build")
    nodeBin = resolvedNodeBin
    inputs.files(ui.dir.asFileTree.matching {
        exclude("node_modules/**", "dist/**", "test-results/**")
    }).withPathSensitivity(PathSensitivity.RELATIVE).withPropertyName("sources")
    outputs.dir(ui.dir.dir("dist")).withPropertyName("dist")
    outputs.cacheIf { true }
}

tasks.named<ProcessResources>("processResources") {
    from(uiBuild) {
        into("static")
    }
}
