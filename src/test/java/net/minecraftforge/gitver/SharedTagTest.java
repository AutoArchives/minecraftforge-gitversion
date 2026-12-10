/*
 * Copyright (c) Forge Development LLC
 * SPDX-License-Identifier: LGPL-2.1-only
 */
package net.minecraftforge.gitver;

import net.minecraftforge.gitver.api.GitVersion;
import org.eclipse.jgit.api.Git;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Tests for the {@code shared_tag} feature: sub-projects inherit the root's tag
 * so they share a common base version, while still incrementing independently
 * based on their own file changes.
 */
class SharedTagTest {
    @TempDir
    Path tempDir;

    private File repo;
    private Git git;

    @BeforeEach
    void setup() throws Exception {
        repo = tempDir.toFile();
        git = Git.init().setDirectory(repo).call();

        // Create directory structure
        Files.createDirectories(repo.toPath().resolve("sub-a"));
        Files.createDirectories(repo.toPath().resolve("sub-b"));

        // .gitversion.toml with shared-tag = true
        Files.writeString(repo.toPath().resolve(".gitversion.toml"), """
                [root]
                shared-tag = true

                [sub-a]
                path = "sub-a"

                [sub-b]
                path = "sub-b"
                """);

        // Initial files
        Files.writeString(repo.toPath().resolve("root.txt"), "root v1");
        Files.writeString(repo.toPath().resolve("sub-a/test.txt"), "sub-a v1");
        Files.writeString(repo.toPath().resolve("sub-b/test.txt"), "sub-b v1");
    }

    @AfterEach
    void teardown() throws Exception {
        if (git != null) git.close();
    }

    private void commitAll(String message) throws Exception {
        git.add().addFilepattern(".").call();
        git.commit().setMessage(message).setSign(false).call();
    }

    private void tag(String name) throws Exception {
        git.tag().setName(name).call();
    }

    private String getVersion(File projectDir) throws Exception {
        try (var gv = GitVersion.builder()
                .root(repo)
                .project(projectDir)
                .config(new File(repo, ".gitversion.toml"))
                .strict(true)
                .build()) {
            return gv.get();
        }
    }

    private String getVersion(String path) throws Exception {
        return getVersion(new File(repo, path));
    }

    private String getRootVersion() throws Exception {
        return getVersion(repo);
    }

    @Test
    void sharedTag_fullLifecycle() throws Exception {
        // Commit 1: touches root.txt, sub-a/test.txt, sub-b/test.txt. Tag: 1.0
        commitAll("initial");
        tag("1.0");

        // Result: {root:1.0.0, sub-a:1.0.0, sub-b:1.0.0}
        assertEquals("1.0.0", getRootVersion(), "root after tag 1.0");
        assertEquals("1.0.0", getVersion("sub-a"), "sub-a after tag 1.0");
        assertEquals("1.0.0", getVersion("sub-b"), "sub-b after tag 1.0");

        // Commit 2: touches sub-a/test.txt
        Files.writeString(repo.toPath().resolve("sub-a/test.txt"), "sub-a changed");
        commitAll("touch sub-a");

        // Result: {root:1.0.0, sub-a:1.0.1, sub-b:1.0.0}
        assertEquals("1.0.0", getRootVersion(), "root unchanged");
        assertEquals("1.0.1", getVersion("sub-a"), "sub-a bumped");
        assertEquals("1.0.0", getVersion("sub-b"), "sub-b unchanged");

        // Commit 3: touches root.txt
        Files.writeString(repo.toPath().resolve("root.txt"), "root changed");
        commitAll("touch root");

        // Result: {root:1.0.1, sub-a:1.0.1, sub-b:1.0.0}
        assertEquals("1.0.1", getRootVersion(), "root bumped");
        assertEquals("1.0.1", getVersion("sub-a"), "sub-a still 1.0.1");
        assertEquals("1.0.0", getVersion("sub-b"), "sub-b still 1.0.0");

        // Commit 4: touches root.txt. Tag: 2.0
        Files.writeString(repo.toPath().resolve("root.txt"), "root v2");
        commitAll("touch root for 2.0");
        tag("2.0");

        // Result: {root:2.0.0, sub-a:2.0.0, sub-b:2.0.0}
        assertEquals("2.0.0", getRootVersion(), "root at new tag");
        assertEquals("2.0.0", getVersion("sub-a"), "sub-a reset at new tag");
        assertEquals("2.0.0", getVersion("sub-b"), "sub-b reset at new tag");
    }

    @Test
    void explicitTagOverridesSharedTag() throws Exception {
        // Sub-projects with explicit tags should keep their own tags even with shared-tag = true
        Files.writeString(repo.toPath().resolve(".gitversion.toml"), """
                [root]
                shared-tag = true
                tag = "app"

                [sub-a]
                path = "sub-a"
                tag = "custom-a"

                [sub-b]
                path = "sub-b"
                """);

        commitAll("initial");
        // Tag with different versions so we can tell which tag each project uses
        tag("app-1.0");
        tag("custom-a-2.0");

        // sub-a uses its explicit tag (custom-a-2.0), NOT the root's (app-1.0)
        assertEquals("2.0.0", getVersion("sub-a"), "sub-a uses its own explicit tag");

        // sub-b has no explicit tag, inherits root's "app" prefix -> app-1.0
        assertEquals("1.0.0", getVersion("sub-b"), "sub-b inherits root tag");
    }

    @Test
    void withoutSharedTag_subprojectsUsePathDefault() throws Exception {
        // Without shared_tag, sub-projects use their path as the tag prefix
        Files.writeString(repo.toPath().resolve(".gitversion.toml"), """
                [root]

                [sub-a]
                path = "sub-a"
                """);

        commitAll("initial");
        // Tag sub-a with its path-derived prefix "sub-a"
        tag("sub-a-1.0");

        assertEquals("1.0.0", getVersion("sub-a"), "sub-a uses path-derived tag");
    }
}
