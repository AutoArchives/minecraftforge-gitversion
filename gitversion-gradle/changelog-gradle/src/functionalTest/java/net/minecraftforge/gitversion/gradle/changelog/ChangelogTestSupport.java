/*
 * Copyright (c) Forge Development LLC
 * SPDX-License-Identifier: LGPL-2.1-only
 */
package net.minecraftforge.gitversion.gradle.changelog;

import net.minecraftforge.gitversion.gradle.common.GitVersionTools;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;

/**
 * Shared helpers for the TestKit functional test drivers in this package.
 *
 * <p>The drivers run plain Gradle builds in temporary project directories. The gitversion tool
 * pinned by the changelog plugin is resolved by those builds; when a locally built fatjar for the
 * pinned version is available (system property {@code changelog.test.toolDir} points at the
 * directory containing it), the drivers provision a file-based maven repository so the test
 * project can resolve the tool without a network download.
 */
final class ChangelogTestSupport {
    private ChangelogTestSupport() {}

    /// The version of the gitversion tool pinned by the changelog plugin.
    static String pinnedVersion() {
        return GitVersionTools.GITVERSION.getModule().getVersion();
    }

    /**
     * Provisions a file-based maven repository containing the locally built gitversion fatjar for
     * the pinned version, under {@code workDir/maven}. Returns the repository root, or null when
     * the system property is unset or no matching fatjar exists (the test project then falls back
     * to the Forge maven repository).
     */
    static Path provisionLocalMavenRepo(Path workDir) throws IOException {
        var toolDir = System.getProperty("changelog.test.toolDir");
        if (toolDir == null)
            return null;
        var version = pinnedVersion();
        var fatjar = Path.of(toolDir).resolve("gitversion-" + version + "-fatjar.jar");
        if (!Files.isRegularFile(fatjar)) {
            System.out.println("functionalTest: no local gitversion " + version + " fatjar at " + fatjar + "; test project will use the Forge maven repository");
            return null;
        }
        var artifactDir = Files.createDirectories(workDir.resolve("maven").resolve("net").resolve("minecraftforge").resolve("gitversion").resolve(version));
        Files.copy(fatjar, artifactDir.resolve("gitversion-" + version + "-fatjar.jar"), StandardCopyOption.REPLACE_EXISTING);
        Files.writeString(artifactDir.resolve("gitversion-" + version + ".pom"), """
            <?xml version="1.0" encoding="UTF-8"?>
            <project xmlns="http://maven.apache.org/POM/4.0.0">
                <modelVersion>4.0.0</modelVersion>
                <groupId>net.minecraftforge</groupId>
                <artifactId>gitversion</artifactId>
                <version>%s</version>
                <packaging>jar</packaging>
            </project>
            """.formatted(version));
        return workDir.resolve("maven");
    }

    /// Groovy repositories block for a test project: local file repo first (when present), Forge maven as fallback.
    static String repositoriesBlock(Path localRepo) {
        if (localRepo == null)
            return """
                repositories {
                    maven { url = 'https://maven.minecraftforge.net' }
                }
                """;
        return """
            repositories {
                maven { url = uri('%s') }
                maven { url = 'https://maven.minecraftforge.net' }
            }
            """.formatted(localRepo.toUri());
    }

    /// Runs a git command in the given directory with a synthetic identity, failing loudly on a non-zero exit.
    static void git(Path dir, String... args) throws Exception {
        var cmd = new ArrayList<String>();
        cmd.add("git");
        cmd.add("-c"); cmd.add("user.name=Changelog FT");
        cmd.add("-c"); cmd.add("user.email=changelog-ft@localhost");
        cmd.addAll(Arrays.asList(args));
        var process = new ProcessBuilder(cmd).directory(dir.toFile()).redirectErrorStream(true).start();
        var output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        var code = process.waitFor();
        if (code != 0)
            throw new AssertionError("git " + String.join(" ", args) + " failed with exit code " + code + ":\n" + output);
    }

    /// Finds the first file with the given name under the given root, or null when there is none.
    static Path findFile(Path root, String name) throws IOException {
        try (var stream = Files.walk(root)) {
            return stream.filter(p -> p.getFileName().toString().equals(name)).findFirst().orElse(null);
        }
    }

    /// Writes a file, creating parent directories as needed.
    static void write(Path dir, String file, String content) throws IOException {
        var path = dir.resolve(file);
        Files.createDirectories(path.getParent());
        Files.writeString(path, content);
    }
}
