import java.nio.file.Files
import java.nio.file.LinkOption

plugins {
    application
}

group = "org.mitre.boogie"
// The CLI is released in lockstep with Boogie: its version is the boogie-arinc version it is built against, plus
// -<cliRevision> for CLI-only releases against the same Boogie version (8.1.0, 8.1.0-1, 8.1.0-2, ...).
val cliRevision: String? = providers.gradleProperty("cliRevision").orNull?.trim()?.takeIf { it.isNotEmpty() }
if (cliRevision != null && !cliRevision.matches(Regex("[1-9][0-9]*"))) {
    throw GradleException("cliRevision must be empty or a positive integer, not '$cliRevision'.")
}
version = listOfNotNull(libs.versions.boogie.get(), cliRevision).joinToString("-")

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

// `boogie --version` reads this resource: the CLI version and the boogie-arinc version it was built against.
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
    useJUnitPlatform()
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
