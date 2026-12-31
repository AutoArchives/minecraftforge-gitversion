/*
 * Copyright (c) Forge Development LLC
 * SPDX-License-Identifier: LGPL-2.1-only
 */
package net.minecraftforge.gitver;

import net.minecraftforge.gitver.api.GitVersion;
import org.eclipse.jgit.api.Git;
import org.eclipse.jgit.lib.PersonIdent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Date;
import java.util.TimeZone;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Tests for {@link GitVersion.Info#getTimestamp()}: the committer time (epoch milliseconds) of the
 * last commit that affects the calculated version — the newest commit between the tag and HEAD matching the
 * applied path filters, or the tag's own commit when the offset is zero (the tag defines the version then).
 */
class VersionCommitTimeTest {
    @TempDir
    Path tempDir;

    private File repo;
    private Git git;

    // Fixed committer times (seconds)
    private static final long T1 = 1_700_000_000L;
    private static final long T2 = 1_700_003_600L;
    private static final long T3 = 1_700_007_200L;

    @BeforeEach
    void setup() throws Exception {
        repo = tempDir.toFile();
        git = Git.init().setDirectory(repo).call();
    }

    @AfterEach
    void teardown() throws Exception {
        if (git != null) git.close();
    }

    private void commitAll(String message, long epochSeconds) throws Exception {
        git.add().addFilepattern(".").call();
        var ident = new PersonIdent("Test", "test@example.com", new Date(epochSeconds * 1000L), TimeZone.getTimeZone("UTC"));
        git.commit().setMessage(message).setAuthor(ident).setCommitter(ident).setSign(false).call();
    }

    private void tag(String name) throws Exception {
        git.tag().setName(name).call();
    }

    private GitVersion version(File projectDir) {
        return GitVersion.builder()
                .root(repo)
                .project(projectDir)
                .config(new File(repo, ".gitversion.toml"))
                .strict(true)
                .build();
    }

    @Test
    void tagOnHead_usesTagCommitTime() throws Exception {
        commitAll("initial", T1);
        tag("1.0");

        try (var gv = version(repo)) {
            assertEquals("1.0.0", gv.get());
            assertEquals(T1 * 1000L, gv.getInfo().getTimestamp(), "offset zero: the tag commit defines the version");
        }
    }

    @Test
    void offsetOne_usesNewestAffectingCommitTime() throws Exception {
        commitAll("initial", T1);
        tag("1.0");
        commitAll("change", T2);

        try (var gv = version(repo)) {
            assertEquals("1.0.1", gv.get());
            assertEquals(T2 * 1000L, gv.getInfo().getTimestamp(), "the commit after the tag affects the version");
        }
    }

    @Test
    void newestCommitWins() throws Exception {
        commitAll("initial", T1);
        tag("1.0");
        commitAll("a", T2);
        commitAll("b", T3);

        try (var gv = version(repo)) {
            assertEquals("1.0.2", gv.get());
            assertEquals(T3 * 1000L, gv.getInfo().getTimestamp(), "the newest affecting commit wins");
        }
    }

    @Test
    void subprojects_trackTheirOwnAffectingCommit() throws Exception {
        Files.createDirectories(repo.toPath().resolve("sub-a"));
        Files.createDirectories(repo.toPath().resolve("sub-b"));
        Files.writeString(repo.toPath().resolve(".gitversion.toml"), """
                [root]
                shared-tag = true

                [sub-a]
                path = "sub-a"

                [sub-b]
                path = "sub-b"
                """);
        Files.writeString(repo.toPath().resolve("root.txt"), "root v1");
        Files.writeString(repo.toPath().resolve("sub-a/test.txt"), "sub-a v1");
        Files.writeString(repo.toPath().resolve("sub-b/test.txt"), "sub-b v1");
        commitAll("initial", T1);
        tag("1.0");

        try (var root = version(repo);
             var subA = version(new File(repo, "sub-a"));
             var subB = version(new File(repo, "sub-b"))) {
            // At the tag: the tag commit defines every version
            assertEquals("1.0.0", root.get());
            assertEquals("1.0.0", subA.get());
            assertEquals("1.0.0", subB.get());
            assertEquals(T1 * 1000L, root.getInfo().getTimestamp());
            assertEquals(T1 * 1000L, subA.getInfo().getTimestamp());
            assertEquals(T1 * 1000L, subB.getInfo().getTimestamp());
        }

        // A commit touching only sub-b bumps sub-b alone
        Files.writeString(repo.toPath().resolve("sub-b/test.txt"), "sub-b v2");
        commitAll("touch sub-b", T2);

        try (var root = version(repo);
             var subA = version(new File(repo, "sub-a"));
             var subB = version(new File(repo, "sub-b"))) {
            assertEquals("1.0.0", root.get(), "root unaffected by sub-b commit");
            assertEquals("1.0.0", subA.get(), "sub-a unaffected by sub-b commit");
            assertEquals("1.0.1", subB.get(), "sub-b bumped");

            assertEquals(T1 * 1000L, root.getInfo().getTimestamp(), "root still anchored to the tag commit");
            assertEquals(T1 * 1000L, subA.getInfo().getTimestamp(), "sub-a still anchored to the tag commit");
            assertEquals(T2 * 1000L, subB.getInfo().getTimestamp(), "sub-b anchored to its new commit");
        }
    }
}
