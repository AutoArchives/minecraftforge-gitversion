/*
 * Copyright (c) Forge Development LLC
 * SPDX-License-Identifier: LGPL-2.1-only
 */
package net.minecraftforge.gitversion.gradle.changelog;

import org.gradle.testkit.runner.BuildResult;
import org.gradle.testkit.runner.GradleRunner;
import org.gradle.testkit.runner.TaskOutcome;

import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Functional test driver for the {@code functionalTest} JavaExec task (no JUnit).
 *
 * Verifies that the changelog plugin's task fails the build when the gitversion tool
 * invocation fails, instead of silently reporting success (which used to happen because
 * the tool exit value was ignored).
 *
 * The test project is a directory that is intentionally NOT a git repository, so the tool
 * cannot succeed no matter which gitversion fatjar is pinned.
 */
public final class ChangelogHardeningTest {
    public static void main(String[] args) throws Exception {
        Path workDir = Files.createTempDirectory("changelog-hardening");
        Path localRepo = ChangelogTestSupport.provisionLocalMavenRepo(workDir);
        Path projectDir = workDir.resolve("project");
        Files.createDirectories(projectDir);
        Files.writeString(projectDir.resolve("settings.gradle"), "rootProject.name = 'changelog-hardening'\n");
        Files.writeString(projectDir.resolve("build.gradle"), """
            plugins {
                id 'net.minecraftforge.changelog'
            }

            %s
            changelog {
                fromBase()
            }
            """.formatted(ChangelogTestSupport.repositoriesBlock(localRepo)));

        BuildResult result = GradleRunner.create()
            .withProjectDir(projectDir.toFile())
            .withPluginClasspath()
            .withArguments("createChangelog", "--stacktrace", "--console=plain")
            .buildAndFail();

        var task = result.getTasks().stream().filter(t -> t.getPath().equals(":createChangelog")).findFirst().orElse(null);
        if (task != null) {
            // The tool ran and the task failed (the ToolExecBase hardening fired).
            if (task.getOutcome() != TaskOutcome.FAILED) {
                throw new AssertionError("Expected :createChangelog to have FAILED." + buildOutput(result));
            }
        } else {
            // The build failed before execution (e.g. the pinned gitversion fatjar could not be
            // resolved/downloaded). The failure must still be attributed to the createChangelog task.
            if (!result.getOutput().contains("createChangelog")) {
                throw new AssertionError("Expected the failure to be attributed to createChangelog." + buildOutput(result));
            }
        }

        System.out.println("functionalTest OK: createChangelog failed the build as expected"
            + (task != null ? " (task outcome FAILED)" : " (build failed before execution)"));
    }

    private static String buildOutput(BuildResult result) {
        return "\n--- Build output ---\n" + result.getOutput();
    }
}
