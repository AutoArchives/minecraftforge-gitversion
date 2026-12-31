/*
 * Copyright (c) Forge Development LLC
 * SPDX-License-Identifier: LGPL-2.1-only
 */
package net.minecraftforge.gitver.internal;

import net.minecraftforge.gitver.api.GitVersionException;
import org.eclipse.jgit.api.Git;
import org.eclipse.jgit.revwalk.RevCommit;
import org.jspecify.annotations.Nullable;

/**
 * The result of counting the commits between a tag and a commit in a <strong>single</strong> walk of the
 * {@linkplain GitUtils#getCommitLogFromTo filtered commit log}:
 * <ul>
 *   <li>{@linkplain #count() the commit count}, in the {@linkplain Util#count(Iterable) counting convention} where
 *       {@code -1} means no commits were counted (the tag was not found or the log was empty),</li>
 *   <li>{@linkplain #lastCommit() the commit that defines the version} — the newest (youngest) commit in the
 *       filtered log, i.e. the newest commit that affects the version, or the tag's own commit when the offset is
 *       zero — or {@code null} when no commits were counted.</li>
 * </ul>
 * <p>
 * Deriving both the offset and the version commit from one walk avoids re-walking the commit tree to compute the
 * {@linkplain GitVersionImpl#Info#getTimestamp() timestamp} separately.
 *
 * @param count      The commit count ({@code -1} when none were counted).
 * @param lastCommit The version-defining commit (newest version-affecting commit, or the tag commit at offset zero),
 *                   or {@code null} when no commits were counted.
 */
record CommitInfo(int count, @Nullable RevCommit lastCommit) {
    /** No commits were counted (the tag was not found or the filtered log was empty). */
    public static final CommitInfo NONE = new CommitInfo(-1, null);

    /**
     * Iterates the filtered {@linkplain GitUtils#getCommitLogFromTo commit log} (youngest first) exactly once,
     * recording both the count and the version-defining commit.
     * <p>
     * When the count is zero (the tag is at HEAD, so the tag defines the version), {@code tagCommit} — the tag's
     * own commit — becomes {@linkplain #lastCommit() the version-defining commit} instead of {@code null}.
     *
     * @param log       The commit log (youngest to oldest); never a {@link java.util.Collection}, so the count follows
     *                  the {@linkplain Util#count(Iterable) start-at-{-1}} convention.
     * @param tagCommit The tag's own commit, used as the version-defining commit when the count is zero,
     *                  or {@code null} when it cannot be determined.
     * @return The commit count and the version-defining commit.
     */
    static CommitInfo of(Iterable<RevCommit> log, @Nullable RevCommit tagCommit) {
        int count = -1;
        @Nullable RevCommit last = null;
        for (var commit : log) {
            count++;
            if (last == null)
                last = commit;
        }

        if (count < 0)
            return NONE;
        if (last == null && tagCommit != null)
            last = tagCommit; // offset zero: the tag's commit defines the version

        return new CommitInfo(count, last);
    }

    /**
     * Gets the commit count as a string. If no commits were counted ({@code -1}), the fallback value is used instead.
     *
     * @param fallback The fallback value to use when no commits were counted
     * @return The commit count as a string, or the fallback value
     */
    public String getAsString(String fallback) {
        return this.count >= 0 ? Integer.toString(this.count) : fallback;
    }

    /**
     * A provider for the commit count of a given tag. This is done in GitVersion in
     * {@link GitVersionImpl#getSubprojectCommitCount(Git, String)} by using
     * {@link GitUtils#countCommits(Git, String, String, Iterable, Iterable)}.
     */
    @SuppressWarnings("JavadocReference")
    @FunctionalInterface
    interface Provider {
        /**
         * Gets the commit count of the given tag.
         *
         * @param git The Git repository to count commits in
         * @param tag The tag to count commits from
         * @return The commit count and the version-defining commit ({@link CommitInfo#NONE} when the tag was not found)
         */
        CommitInfo get(Git git, String tag) throws GitVersionException;
    }
}
