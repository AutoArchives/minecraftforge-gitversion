/*
 * Copyright (c) Forge Development LLC
 * SPDX-License-Identifier: LGPL-2.1-only
 */
package net.minecraftforge.gitver.internal;

import org.eclipse.jgit.api.Git;
import org.eclipse.jgit.lib.ObjectId;
import org.eclipse.jgit.lib.PersonIdent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Date;
import java.util.List;
import java.util.TimeZone;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * Tests for {@link CommitInfo} via {@link GitUtils#countCommits}: the version-defining commit must never be
 * {@code null} when a tag was found — at offset zero it is the tag's own commit (the tag defines the version then).
 */
class CommitInfoTest {
    @TempDir
    Path tempDir;

    private Git git;

    @BeforeEach
    void setup() throws Exception {
        this.git = Git.init().setDirectory(this.tempDir.toFile()).call();
    }

    @AfterEach
    void teardown() throws Exception {
        if (this.git != null)
            this.git.close();
    }

    private void commit(String message) throws Exception {
        Files.writeString(this.tempDir.resolve("file.txt"), message);
        this.git.add().addFilepattern(".").call();
        var ident = new PersonIdent("Test", "test@example.com", new Date(), TimeZone.getTimeZone("UTC"));
        this.git.commit().setMessage(message).setAuthor(ident).setCommitter(ident).setSign(false).call();
    }

    private void tag(String name) throws Exception {
        this.git.tag().setName(name).call();
    }

    private ObjectId head() throws Exception {
        return this.git.getRepository().resolve("HEAD");
    }

    @Test
    void tagAtHead_lastCommitIsTheTagCommit() throws Exception {
        this.commit("one");
        this.commit("two");
        this.tag("1.0");

        var info = GitUtils.countCommits(this.git, "1.0", "", List.of(), List.of());

        assertEquals(0, info.count(), "offset zero at the tag");
        assertNotNull(info.lastCommit(), "offset zero: the tag's commit must be the version-defining commit, not null");
        assertEquals(this.head(), info.lastCommit().getId());
        assertEquals("0", info.getAsString("fallback"));
    }

    @Test
    void tagAtHead_singleCommitRepo_lastCommitIsTheTagCommit() throws Exception {
        this.commit("one");
        this.tag("1.0");

        var info = GitUtils.countCommits(this.git, "1.0", "", List.of(), List.of());

        assertEquals(0, info.count(), "offset zero at the tag");
        assertNotNull(info.lastCommit(), "single-commit repo at the tag: the tag's commit, not null");
        assertEquals(this.head(), info.lastCommit().getId());
    }

    @Test
    void offsetN_lastCommitIsTheNewestAffectingCommit() throws Exception {
        this.commit("one");
        this.tag("1.0");
        this.commit("two");
        this.commit("three");

        var info = GitUtils.countCommits(this.git, "1.0", "", List.of(), List.of());

        assertEquals(2, info.count());
        assertNotNull(info.lastCommit());
        assertEquals(this.head(), info.lastCommit().getId(), "the newest commit after the tag defines the version");
        assertEquals("2", info.getAsString("fallback"));
    }

    @Test
    void missingTag_isNone() throws Exception {
        this.commit("one");
        this.tag("1.0");

        var info = GitUtils.countCommits(this.git, "9.9", "", List.of(), List.of());

        assertEquals(-1, info.count());
        assertNull(info.lastCommit(), "no tag, no commit: only here may lastCommit be null");
        assertEquals("fallback", info.getAsString("fallback"));
    }
}
