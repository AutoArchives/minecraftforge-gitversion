/*
 * Copyright (c) Forge Development LLC
 * SPDX-License-Identifier: LGPL-2.1-only
 */
package net.minecraftforge.gitver;

import net.minecraftforge.gitver.api.GitVersion;
import org.eclipse.jgit.api.Git;
import org.eclipse.jgit.lib.Constants;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

/// Tests for the changelog fallback: when the anchor tag does not exist, `generateChangelog`
/// should not error — it should log a warning and build the changelog from the last 150 commits.
class ChangelogFallbackTest {
    @TempDir
    Path tempDir;

    private File repo;
    private Git git;

    @BeforeEach
    void setup() throws Exception {
        repo = tempDir.toFile();
        git = Git.init().setDirectory(repo).call();

        Files.writeString(repo.toPath().resolve(".gitversion.toml"), """
                [root]
                tag-prefix = "test-"
                """);

        // Create 200 commits so the "last 150" fallback is meaningful.
        for (int i = 0; i < 200; i++) {
            Files.writeString(repo.toPath().resolve("file.txt"), "content " + i);
            git.add().addFilepattern(".").call();
            git.commit().setMessage("commit " + i).setSign(false).call();
        }
    }

    @AfterEach
    void teardown() throws Exception {
        if (git != null) git.close();
    }

    private GitVersion newVersion() throws Exception {
        return GitVersion.builder()
            .root(repo)
            .project(repo)
            .config(new File(repo, ".gitversion.toml"))
            .strict(true)
            .build();
    }

    @Test
    void changelog_missingTag_fallsBackToLast150() throws Exception {
        try (var gv = newVersion()) {
            // "test-9.9" does not exist. Before the fix this threw InvalidObjectIdException and failed the build.
            String changelog = gv.generateChangelog("test-9.9", null, true);
            assertNotNull(changelog, "changelog should not be null");
            assertFalse(changelog.isEmpty(), "changelog should not be empty (fallback to the last 150 commits)");
            // The most recent commit is within the last 150, so it should appear.
            assertTrue(changelog.contains("commit 199"), "changelog should include the most recent commit");
            // commit 50 is the 150th-most-recent, so it is the oldest in the fallback window.
            assertTrue(changelog.contains("commit 50"), "changelog should include commit 50 (oldest of the last 150)");
        }
    }

    @Test
    void changelog_validTag_usesAnchor() throws Exception {
        // Tag commit 100 (the 101st commit) as test-1.0.
        var head = git.getRepository().resolve(Constants.HEAD);
        org.eclipse.jgit.revwalk.RevObject commit100 = null;
        try (var rw = new org.eclipse.jgit.revwalk.RevWalk(git.getRepository())) {
            rw.markStart(rw.parseCommit(head));
            for (int i = 0; i <= 100; i++) {
                commit100 = rw.next();
            }
        }
        git.tag().setName("test-1.0").setObjectId(commit100).call();

        try (var gv = newVersion()) {
            String changelog = gv.generateChangelog("test-1.0", null, true);
            assertNotNull(changelog);
            assertFalse(changelog.isEmpty(), "changelog from a valid tag should not be empty");
            // From tag (commit 100) to HEAD (commit 199): commit 199 should be present.
            assertTrue(changelog.contains("commit 199"), "changelog should include the most recent commit");
        }
    }
}
