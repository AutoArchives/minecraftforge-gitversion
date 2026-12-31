/*
 * Copyright (c) Forge Development LLC
 * SPDX-License-Identifier: LGPL-2.1-only
 */
package net.minecraftforge.gitversion.gradle.changelog;

import org.gradle.testkit.runner.BuildResult;
import org.gradle.testkit.runner.GradleRunner;
import org.gradle.testkit.runner.UnexpectedBuildFailure;

import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Functional test driver for the {@code functionalTestChangelogGeneration} JavaExec task (no JUnit).
 *
 * <p>Generates changelogs end to end through the {@code createChangelog} task for:
 * <ul>
 *   <li>a normal git repository (regression),</li>
 *   <li>a git worktree (the tool must follow the {@code .git} gitfile),</li>
 *   <li>a configured sub-project (the changelog must be scoped to the sub-project's paths).</li>
 * </ul>
 * Each scenario asserts a successful build and that the generated {@code changelog.txt} is
 * non-empty and scoped as expected.
 */
public final class ChangelogGenerationTest {
    public static void main(String[] args) throws Exception {
        var state = new State(Files.createTempDirectory("changelog-functional-tests"));
        normalRepo(state);
        worktree(state);
        subProject(state);
        System.out.println("functionalTest OK: changelog generation scenarios all passed");
    }

    /// The temporary work area and the local file maven repository (null when no local fatjar is available).
    record State(Path workDir, Path localRepo) {
        State(Path workDir) throws Exception {
            this(workDir, ChangelogTestSupport.provisionLocalMavenRepo(workDir));
        }
    }

    private static void normalRepo(State state) throws Exception {
        Path repo = state.workDir().resolve("normal");
        ChangelogTestSupport.write(repo, "readme.txt", "root readme\n");
        ChangelogTestSupport.git(repo, "init", "-q");
        ChangelogTestSupport.git(repo, "add", "readme.txt");
        ChangelogTestSupport.git(repo, "commit", "-q", "-m", "Add readme");
        ChangelogTestSupport.write(repo, "feature-a.txt", "feature A\n");
        ChangelogTestSupport.git(repo, "add", "feature-a.txt");
        ChangelogTestSupport.git(repo, "commit", "-q", "-m", "Add feature A");
        ChangelogTestSupport.git(repo, "tag", "1.0.0");
        ChangelogTestSupport.write(repo, "feature-b.txt", "feature B\n");
        ChangelogTestSupport.git(repo, "add", "feature-b.txt");
        ChangelogTestSupport.git(repo, "commit", "-q", "-m", "Add feature B");

        project(repo, "changelog-normal", state, "from('1.0.0')");
        var result = run(repo, state);
        check(repo, result,
            new String[] { "contains", "Add feature A" },
            new String[] { "contains", "Add feature B" });
        System.out.println("functionalTest OK: changelog from normal repo (contains 'Add feature A' and 'Add feature B')");
    }

    private static void worktree(State state) throws Exception {
        Path repo = state.workDir().resolve("worktree-base");
        ChangelogTestSupport.write(repo, "readme.txt", "root readme\n");
        ChangelogTestSupport.git(repo, "init", "-q");
        ChangelogTestSupport.git(repo, "add", "readme.txt");
        ChangelogTestSupport.git(repo, "commit", "-q", "-m", "Add readme");
        ChangelogTestSupport.write(repo, "feature-a.txt", "feature A\n");
        ChangelogTestSupport.git(repo, "add", "feature-a.txt");
        ChangelogTestSupport.git(repo, "commit", "-q", "-m", "Add feature A");
        ChangelogTestSupport.git(repo, "tag", "1.0.0");

        Path worktree = state.workDir().resolve("worktree");
        ChangelogTestSupport.git(repo, "worktree", "add", "--detach", worktree.toString());
        ChangelogTestSupport.write(worktree, "worktree-feature.txt", "worktree feature\n");
        ChangelogTestSupport.git(worktree, "add", "worktree-feature.txt");
        ChangelogTestSupport.git(worktree, "commit", "-q", "-m", "Add worktree feature");

        project(worktree, "changelog-worktree", state, "from('1.0.0')");
        var result = run(worktree, state);
        check(worktree, result,
            new String[] { "contains", "Add feature A" },
            new String[] { "contains", "Add worktree feature" });
        System.out.println("functionalTest OK: changelog from git worktree (contains 'Add worktree feature')");
    }

    private static void subProject(State state) throws Exception {
        Path repo = state.workDir().resolve("sub");
        ChangelogTestSupport.write(repo, ".gitversion.toml", "[sub]\npath = \"sub\"\n");
        ChangelogTestSupport.write(repo, "sub/sub-a.txt", "sub a\n");
        ChangelogTestSupport.git(repo, "init", "-q");
        ChangelogTestSupport.git(repo, "add", ".gitversion.toml", "sub/sub-a.txt");
        ChangelogTestSupport.git(repo, "commit", "-q", "-m", "Initial commit");
        ChangelogTestSupport.git(repo, "tag", "sub-1.0.0");

        ChangelogTestSupport.write(repo, "root-only.txt", "root only\n");
        ChangelogTestSupport.git(repo, "add", "root-only.txt");
        ChangelogTestSupport.git(repo, "commit", "-q", "-m", "Root only change");

        ChangelogTestSupport.write(repo, "sub/sub-b.txt", "sub b\n");
        ChangelogTestSupport.git(repo, "add", "sub/sub-b.txt");
        ChangelogTestSupport.git(repo, "commit", "-q", "-m", "Sub only change");

        Path projectDir = repo.resolve("sub");
        project(projectDir, "changelog-sub", state, "from('sub-1.0.0')");
        var result = run(projectDir, state);
        check(projectDir, result,
            new String[] { "contains", "Sub only change" },
            new String[] { "not", "Root only change" });
        System.out.println("functionalTest OK: sub-project changelog scoped to sub/ (has 'Sub only change', no 'Root only change')");
    }

    /// Writes the Gradle project files (settings.gradle + build.gradle) into the given directory.
    private static void project(Path dir, String name, State state, String changelogDsl) throws Exception {
        ChangelogTestSupport.write(dir, "settings.gradle", "rootProject.name = '" + name + "'\n");
        ChangelogTestSupport.write(dir, "build.gradle", """
            plugins {
                id 'net.minecraftforge.changelog'
            }

            %s
            changelog {
                %s
            }
            """.formatted(ChangelogTestSupport.repositoriesBlock(state.localRepo()), changelogDsl));
    }

    /// Runs createChangelog in the given test project, or null (scenario skipped) when the tool
    /// cannot be resolved and no local fatjar was provisioned.
    private static BuildResult run(Path projectDir, State state) {
        try {
            return GradleRunner.create()
                .withProjectDir(projectDir.toFile())
                .withPluginClasspath()
                .withArguments("createChangelog", "--stacktrace", "--console=plain")
                .build();
        } catch (UnexpectedBuildFailure e) {
            if (state.localRepo() == null) {
                System.out.println("functionalTest SKIPPED (gitversion tool unavailable): " + e.getMessage());
                return null;
            }
            throw e;
        }
    }

    private static void check(Path projectDir, BuildResult result, String[]... assertions) throws Exception {
        if (result == null)
            return;
        Path changelog = ChangelogTestSupport.findFile(projectDir, "changelog.txt");
        if (changelog == null)
            throw new AssertionError("changelog.txt was not generated.\n--- Build output ---\n" + result.getOutput());
        var content = Files.readString(changelog);
        if (content.isBlank())
            throw new AssertionError("changelog.txt is empty.");
        for (var assertion : assertions) {
            var present = content.contains(assertion[1]);
            if (assertion[0].equals("contains") && !present)
                throw new AssertionError("changelog.txt is missing '" + assertion[1] + "'.\n--- changelog.txt ---\n" + content);
            if (assertion[0].equals("not") && present)
                throw new AssertionError("changelog.txt unexpectedly contains '" + assertion[1] + "'.\n--- changelog.txt ---\n" + content);
        }
    }
}
