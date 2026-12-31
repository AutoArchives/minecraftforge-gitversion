/*
 * Copyright (c) Forge Development LLC
 * SPDX-License-Identifier: LGPL-2.1-only
 */
package net.minecraftforge.gitversion.gradle;

import org.gradle.api.file.Directory;
import org.gradle.api.provider.Provider;
import org.jetbrains.annotations.Unmodifiable;
import org.jspecify.annotations.Nullable;

import java.io.Serializable;
import java.util.List;
import java.util.function.Supplier;

public sealed interface GitVersion extends Supplier<String> permits GitVersionExtension, GitVersionInternal {
    /* VERSIONING */

    String getVersion();

    @Override
    default String get() {
        return this.getVersion();
    }

    /* INFO */

    Provider<Info> getInfo();

    Provider<String> getUrl();

    /**
     * The committer time, in epoch milliseconds, of the last commit that affects this project's version:
     * the newest commit between the current tag and HEAD that matches the applied path filters, or the
     * tag's own commit when there are none (the tag defines the version then). Intended as a stable,
     * reproducible "build time" anchor (e.g. for timestamps embedded in jars).
     *
     * The provider is empty (not {@code 0}) when unknown, so assigning it to
     * {@code reproducibleFileTimestamp} falls back to the build time instead of stamping 1970.
     *
     * @return The version commit time in epoch milliseconds
     * @see Info#getTimestamp()
     */
    Provider<Long> getTimestamp();

    sealed interface Info extends Serializable permits GitVersionInternal.Info {
        String getVersion();

        String getTag();

        String getOffset();

        String getHash();

        String getBranch();

        String getBranch(boolean versionFriendly);

        String getCommit();

        String getAbbreviatedId();

        /**
         * @return The committer time, in epoch milliseconds, of the last commit that affects
         * {@linkplain #getVersion() the version} — see {@code GitVersion.Info} in the core library.
         * {@code 0} when unknown (e.g. the tool output predates this field).
         */
        long getTimestamp();
    }


    /* FILTERING */

    Provider<String> getTagPrefix();

    @Unmodifiable
    Provider<List<String>> getFilters();

    /**
     * The paths (relative to the repository root) whose changes count toward this project's version.
     * For a subproject this is its own shared build inputs plus any project-specific ones.
     */
    @Unmodifiable
    Provider<List<String>> getIncludePaths();

    /**
     * The paths (relative to the repository root) whose changes do NOT count toward this project's version.
     */
    @Unmodifiable
    Provider<List<String>> getExcludePaths();


    /* FILE SYSTEM */

    Provider<Directory> getGitDir();

    Provider<Directory> getRootDir();

    Provider<Directory> getWorkingDir();


    /* TAG HELPERS */

    /**
     * Computes the "last major" of a tag: the first octet of the numerical version followed by {@code .0}.
     * <p>
     * The tag prefix (everything up to and including the last {@code -}) is preserved. For example,
     * {@code fmlloader-1.1} becomes {@code fmlloader-1.0} and {@code 66.3} becomes {@code 66.0}.
     * This is useful as a changelog start point, anchoring the changelog to the first version of the
     * current major series.
     *
     * @param tag The full tag (including any tag prefix)
     * @return The last major tag, or the input if it is null or empty
     */
    static String lastMajor(@Nullable String tag) {
        if (tag == null || tag.isEmpty()) return tag;
        var dash = tag.lastIndexOf('-');
        var prefix = dash < 0 ? "" : tag.substring(0, dash + 1);
        var version = dash < 0 ? tag : tag.substring(dash + 1);
        var dot = version.indexOf('.');
        var major = dot < 0 ? version : version.substring(0, dot);
        return prefix + major + ".0";
    }

    /**
     * The "last major" of this project's current tag, as a provider (see {@link #lastMajor(String)}).
     */
    default Provider<String> lastMajor() {
        // The core stores the tag WITHOUT its prefix (e.g. "1.1"), so fold the prefix back in to
        // produce a resolvable git ref such as "fmlcore-1.0".
        return this.getInfo().map(info -> GitVersion.lastMajor(this.getTagPrefix().get() + info.getTag()));
    }


    /* WORKING TREE */

    /**
     * Returns whether there are any uncommitted changes (staged, unstaged, or untracked) to the files that
     * count toward this project's version: the project's own folder plus its {@linkplain #getIncludePaths()
     * include paths}, minus its {@linkplain #getExcludePaths() exclude paths}. Computed by the GitVersion
     * library (jgit) and reported alongside the version. Useful for a fast "did this project change since
     * it was built?" check without re-reading every file.
     *
     * @return {@code true} if there are uncommitted changes that would affect the version, {@code false}
     * otherwise (including when the value is unavailable)
     */
    boolean hasUncommittedChanges();
}
