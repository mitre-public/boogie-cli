import java.nio.file.Files
import java.nio.file.LinkOption

plugins {
    application
}

group = "org.mitre.boogie"
// The CLI is released in lockstep with Boogie: its version is the Boogie version it is built against, or a CLI-only
// revision of it (8.1.0, 8.1.0-1, 8.1.0-2, ...). cliRevision names the revision with its Boogie version, e.g.
// 8.1.0-1, and is ignored once Boogie's version changes, so a dependency update needs no other edit.
val boogieVersion: String = libs.versions.boogie.get()
val cliRevision: String? = providers.gradleProperty("cliRevision").orNull?.trim()?.takeIf { it.isNotEmpty() }
val revision = cliRevision?.let { Regex("(.+)-([1-9][0-9]*)").matchEntire(it) }
    ?: cliRevision?.let {
        throw GradleException("cliRevision must be empty or BOOGIE_VERSION-N, e.g. $boogieVersion-1, not '$it'.")
    }
version = if (revision != null && revision.groupValues[1] == boogieVersion) cliRevision!! else boogieVersion

repositories {
    mavenCentral()
}

application {
    applicationName = "boogie"
    mainClass.set("org.mitre.boogie.cli.BoogieCli")
}

dependencies {
    implementation(libs.boogie.arinc)
    implementation(libs.boogie.dafif)
    // boogie-arinc logs through SLF4J; a command-line viewer keeps stderr for its own diagnostics.
    runtimeOnly(libs.slf4j.nop)

    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.launcher)
}

// Compile for Java 17 with whatever JDK runs the build (17 or later), rather than a toolchain, so packagers such as
// Homebrew can build with the JDK they provide without Gradle downloading another one.
tasks.withType<JavaCompile>().configureEach {
    options.release.set(17)
    options.encoding = "UTF-8"
}

// `boogie --version` reads this resource: the CLI version and the Boogie version it was built against. Boogie releases
// boogie-arinc and boogie-dafif together, so libs.versions.toml has one version for both.
val versionResources = layout.buildDirectory.dir("generated/version-resources")
val generateVersionResource = tasks.register<WriteProperties>("generateVersionResource") {
    destinationFile.set(versionResources.map { it.file("org/mitre/boogie/cli/version.properties") })
    property("version", project.version.toString())
    property("boogieVersion", libs.versions.boogie.get())
}
sourceSets.main {
    resources.srcDir(files(versionResources).builtBy(generateVersionResource))
}

tasks.jar {
    manifest {
        attributes("Implementation-Title" to "boogie", "Implementation-Version" to project.version)
    }
}

tasks.test {
    // Integration tests read real data sets; run them with the integration task.
    useJUnitPlatform {
        excludeTags("INTEGRATION")
    }
    systemProperty("boogie.expectedVersion", project.version.toString())
    systemProperty("boogie.expectedBoogieVersion", libs.versions.boogie.get())
    testLogging {
        events("passed", "skipped", "failed")
    }
}

// `install` is the CLI's `make install`, in the layout Homebrew uses for Java tools: the installDist directory is
// copied to <prefix>/libexec/boogie and <prefix>/bin/boogie links to its launcher. The copy is independent of the
// checkout, so `clean` and branch switches leave the command working. -Pprefix chooses the prefix (default ~/.local);
// a leading ~ is expanded, and a relative prefix is resolved against the repository root.
val userHome: String = providers.systemProperty("user.home").get()
val installPrefix: File = providers.gradleProperty("prefix").orNull
    ?.takeIf { it.isNotBlank() }
    ?.let { if (it == "~" || it.startsWith("~/")) userHome + it.drop(1) else it }
    ?.let { rootDir.resolve(it).normalize() }
    ?: File(userHome, ".local")
val installHome = installPrefix.resolve("libexec/boogie")
val installLink = installPrefix.resolve("bin/boogie")

tasks.register<Sync>("install") {
    group = "distribution"
    description = "Installs the boogie command as $installLink (choose the prefix with -Pprefix)."
    from(tasks.installDist)
    exclude("bin/*.bat")
    into(installHome)
    // Gradle cannot see changes made outside the build, such as a deleted link, so always copy and relink.
    doNotTrackState("installs outside the build directory")

    val appDir = installHome
    val launcher = installHome.resolve("bin/boogie")
    val link = installLink
    doFirst {
        // Sync deletes anything else in its destination, so, like installDist, only replace an earlier installation.
        if (appDir.list()?.isNotEmpty() == true && !(appDir.resolve("lib").isDirectory && launcher.isFile)) {
            throw GradleException("$appDir is not a boogie installation; remove it or choose another -Pprefix.")
        }
        if (Files.exists(link.toPath(), LinkOption.NOFOLLOW_LINKS) && !Files.isSymbolicLink(link.toPath())) {
            throw GradleException("$link already exists and is not a link; remove it or choose another -Pprefix.")
        }
    }
    doLast {
        val bin = link.parentFile
        Files.createDirectories(bin.toPath())
        Files.deleteIfExists(link.toPath())
        Files.createSymbolicLink(link.toPath(), bin.toPath().relativize(launcher.toPath()))
        logger.lifecycle("Installed $link")
        if (System.getenv("PATH").orEmpty().split(File.pathSeparator).none { File(it) == bin }) {
            logger.lifecycle("$bin is not on PATH; add this line to your shell profile: export PATH=\"$bin:\$PATH\"")
        }
    }
}

tasks.register<Delete>("uninstall") {
    group = "distribution"
    description = "Removes the boogie command installed as $installLink (choose the prefix with -Pprefix)."
    delete(installHome)

    val launcher = installHome.resolve("bin/boogie")
    val link = installLink
    doFirst {
        // Remove the link only if install made it; a different boogie is not ours to delete.
        val path = link.toPath()
        if (Files.isSymbolicLink(path) && path.resolveSibling(Files.readSymbolicLink(path)).normalize() == launcher.toPath()) {
            Files.delete(path)
        }
    }
}

// Smoke tests run the installed command against real data: public CIFP and XML samples from mitre-public/boogie, and,
// with access, the private mitre-tdp/boogie-test data. -PsmokeData chooses the data directory (default build/smoke-data).
val smokeData: String = providers.gradleProperty("smokeData").orNull?.takeIf { it.isNotBlank() }
    ?: layout.buildDirectory.dir("smoke-data").get().asFile.path

val fetchSmokeData = tasks.register<Exec>("fetchSmokeData") {
    group = "verification"
    description = "Downloads the smoke test data into $smokeData, skipping files already there."
    commandLine("bash", ".github/scripts/fetch-smoke-data.sh", smokeData)
}

tasks.register<Test>("integration") {
    group = "verification"
    description = "Runs the INTEGRATION-tagged tests over the complete data sets in $smokeData."
    testClassesDirs = sourceSets.test.get().output.classesDirs
    classpath = sourceSets.test.get().runtimeClasspath
    useJUnitPlatform {
        includeTags("INTEGRATION")
    }
    dependsOn(fetchSmokeData)
    systemProperty("boogie.smokeData", smokeData)
    maxHeapSize = "1g"
    testLogging {
        events("passed", "skipped", "failed")
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
}

tasks.register<Exec>("smoke") {
    group = "verification"
    description = "Runs the installed boogie command against real data in $smokeData."
    dependsOn(tasks.installDist, fetchSmokeData)
    commandLine("bash", ".github/scripts/smoke.sh", layout.buildDirectory.file("install/boogie/bin/boogie").get().asFile.path,
        smokeData)
}
