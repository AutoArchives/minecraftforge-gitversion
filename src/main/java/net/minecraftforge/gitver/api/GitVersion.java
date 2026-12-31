/*
 * Copyright (c) Forge Development LLC
 * SPDX-License-Identifier: LGPL-2.1-only
 */
package net.minecraftforge.gitver.api;

import net.minecraftforge.gitver.internal.GitVersionImpl;
import net.minecraftforge.gitver.internal.GitVersionInternal;
import org.jetbrains.annotations.Unmodifiable;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.NullUnmarked;
import org.jspecify.annotations.Nullable;

import java.io.File;
import java.io.Serializable;
import java.util.Collection;
import java.util.List;
import java.util.function.Supplier;

/**
 * The heart of the GitVersion library. Information about how GitVersion operates can be found on the
 * <a href="https://github.com/MinecraftForge/GitVersion">path page</a>.
 */
public sealed interface GitVersion extends Supplier<String>, AutoCloseable permits GitVersionInternal {
    /* BUILDER */

    /**
     * Creates a new builder to build a GitVersion instance. The varying parameters and ephemeral availability warrant
     * this instead of using multiple {@code #of} methods.
     *
     * @return A new builder
     */
    static Builder builder() {
        return GitVersionInternal.builder();
    }

    /**
     * A builder for creating a {@link GitVersion} instance.
     * <p>
     * At a bare minimum, the root or project directory must be set. If the project directory is not set, it will
     * default to the root directory. If the root directory is not set, it will attempt to find the root directory
     * automatically from the project directory. If the git directory is not set, it will default to {@code .git} in the
     * root directory.
     */
    @NullUnmarked
    sealed interface Builder permits GitVersionInternal.Builder {
        /**
         * Sets the git directory for the GitVersion instance. Ideally, this should be located in the root directory.
         *
         * @param gitDir The git directory
         * @return This builder
         */
        Builder gitDir(File gitDir);

        /**
         * Sets the root directory for the GitVersion instance.
         *
         * @param root The root directory
         * @return This builder
         */
        Builder root(File root);

        /**
         * Sets the project directory for the GitVersion instance.
         *
         * @param project The project directory
         * @return This builder
         */
        Builder project(File project);

        Builder config(File config);

        /**
         * Sets the config to use for the GitVersion instance.
         *
         * @param config The config
         * @return This builder
         */
        Builder config(@NonNull GitVersionConfig config);

        Builder strict(boolean strict);

        Builder commit(@Nullable String ref);

        /**
         * Builds the GitVersion instance.
         *
         * @return The GitVersion instance
         * @throws IllegalArgumentException If neither the root nor project directory is set
         * @throws GitVersionException      If an error occurs during construction
         */
        GitVersion build();
    }


    /* VERSIONING */

    /**
     * Calculates a version number in the form
     * <code>{@link GitVersionImpl.Info#getTag() tag}.{@link GitVersionImpl.Info#getOffset() offset}</code>. The default
     * GitVersion implementation will cache this version after it has been first queried.
     * <p>
     * If the {@code .gitversion.toml} config specifies branches, the current branch must match that within the branches
     * String array (or it must be a detached HEAD). If it doesn't match, <code>-{@link Info#getBranch(boolean) branch}</code>
     * will be appended to the version number.
     *
     * @return The calculated version number.
     */
    @Override
    String get();

    /**
     * Calculates the "last major" tag for a given tag: the first octet of the numerical version followed by
     * {@code .0}. For example, {@code fmlloader-1.1} becomes {@code fmlloader-1.0} and {@code 66.3} becomes
     * {@code 66.0}.
     * <p>
     * This is useful as a {@linkplain #generateChangelog(String, String, boolean) changelog} start point, anchoring
     * the changelog to the first version of the current major series.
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


    /* CHANGELOG */

    /**
     * Attempts to generate a changelog using the parameters given to this GitVersion.
     * <p>
     * If {@linkplain Builder#strict(boolean) strict mode} is disabled, this method will return an empty string instead
     * of throwing an exception.
     *
     * @param start     The tag or commit hash to start the changelog from, or {@code null} to start from the current
     * @param url       The URL to the repository, or {@code null} to attempt to use the
     *                  {@linkplain #getUrl() auto-calculated URL} (if available)
     * @param plainText Whether to generate the changelog in plain text ({@code} false to use Markdown formatting)
     * @return The generated changelog
     * @throws GitVersionException If changelog fails to generate (in {@linkplain Builder#strict(boolean) strict mode})
     */
    String generateChangelog(@Nullable String start, @Nullable String url, boolean plainText) throws GitVersionException;


    /* INFO */

    /**
     * Gets {@link Info info} of the current state of the Git repository. This is used to generate the version string,
     * and is exposed here to allow access to other parts of the version (or general) information.
     * <p>
     * This object is lazily recalculated whenever one of the values of this version object change, such as the tag
     * prefix or match filters. As such, it is recommended not to cache the result of this method.
     *
     * @return Information about the current state of the Git repository
     * @see Info
     */
    Info getInfo() throws GitVersionException;

    /**
     * Checks the working tree for uncommitted changes (staged, unstaged, or untracked) that would
     * affect this version if they were committed.
     * <p>
     * A change counts when its path (relative to the {@linkplain #getRoot() root}) is under any of the
     * {@linkplain #getIncludes() include} paths — or anywhere, if no include paths are declared — and is
     * not under any of the {@linkplain #getExcludes() exclude} paths.
     *
     * @return {@code true} if there are uncommitted changes that would affect the version
     */
    boolean hasUncommittedChanges();

    /**
     * Gets the URL of the Git repository. This is used to generate the changelog, and is exposed here to allow access
     * to it for other purposes, such as setting links in a Maven POM.
     *
     * @return The URL of the Git repository, or {@code null} if there is none
     */
    @Nullable String getUrl();

    /**
     * Represents information about a git repository. This can be used to access other information when the standard
     * versioning methods in {@link GitVersion} do not suffice.
     */
    sealed interface Info extends Serializable permits GitVersionInternal.Info {
        /** @return The calculated version */
        String getVersion();

        /** @return The current tag as described by the Git repository using the applied filters */
        String getTag();

        /**
         * @return The commit offset from the {@linkplain #getTag() current tag} to {@code HEAD} using the applied
         * filters
         */
        String getOffset();

        /** @return The hash as described by the Git repository */
        String getHash();

        /**
         * @return The current branch
         * @see #getBranch(boolean)
         */
        String getBranch();

        /**
         * Gets the current branch, optionally formatted to be more version string friendly. This is done by replacing
         * any forward-slashes ({@code /}) with hyphens ({@code -}). If the branch is a pull request branch, it is
         * formatted as {@code pr} followed by the pull request number.
         *
         * @param versionFriendly Whether to format the branch to make it version string friendly
         * @return The current branch
         */
        String getBranch(boolean versionFriendly);

        /**
         * @return The long {@code HEAD} commit hash
         * @see #getAbbreviatedId()
         */
        String getCommit();

        /**
         * @return The short {@code HEAD} commit hash
         * @see #getCommit()
         */
        String getAbbreviatedId();

        /**
         * @return The committer time, in epoch milliseconds, of the last commit that affects
         * {@linkplain #getVersion() the version} — the newest commit between the {@linkplain #getTag() current tag}
         * and the end commit that matches the applied path filters, or the tag's own commit when there are none
         * (the tag defines the version then). {@code 0} when it cannot be determined. Useful as a stable,
         * reproducible "build time" anchor for derived artifacts (e.g. timestamps embedded in jars).
         */
        long getTimestamp();
    }


    /* FILTERING */

    /** @return The tag prefix used when filtering tags */
    String getTagPrefix();

    @Unmodifiable Collection<String> getBranches();

    /** @return The filters used when filtering tags (excluding the {@linkplain #getTagPrefix() tag prefix}) */
    @Unmodifiable Collection<String> getFilters();


    /* FILE SYSTEM */

    /** @return The {@code .git} directory containing the Git repository */
    File getGitDir();

    /** @return The root directory of the Git repository, ideally containing the {@linkplain #getGitDir() git directory} */
    File getRoot();

    /** @return The path directory, which may or may not also be the {@linkplain #getRoot() root} */
    File getProject();

    /**
     * Gets the relative {@linkplain #getProject() path} path string. This could be an empty string if the path
     * directory is the same as the {@linkplain #getRoot() root}.
     * <p>
     * This path string is calculated using the
     * {@linkplain java.nio.file.Path#relativize(java.nio.file.Path) relative path} from the root.
     *
     * @return The relative path string
     */
    String getProjectPath();

    /**
     * Gets the relative path string of a given file.
     * <p>
     * This path string is calculated using the
     * {@linkplain java.nio.file.Path#relativize(java.nio.file.Path) relative path} from either the
     * {@linkplain #getProject() path}.
     *
     * @param file The file to get the relative path to
     * @return The relative path string
     */
    String getRelativePath(File file);

    /**
     * Gets the relative path string of a given file.
     * <p>
     * This path string is calculated using the
     * {@linkplain java.nio.file.Path#relativize(java.nio.file.Path) relative path} from either the
     * {@linkplain #getRoot() root} or the {@linkplain #getProject() path}, depending on the {@code fromRoot} boolean
     * parameter.
     *
     * @param fromRoot Whether to get the relative path from the root ({@code true}) or the path ({@code false})
     * @param file     The file to get the relative path to
     * @return The relative path string
     */
    String getRelativePath(boolean fromRoot, File file);


    /* MANUAL PATHS */

    @Unmodifiable Collection<File> getIncludes();

    @Unmodifiable Collection<File> getExcludes();


    /* SUBPROJECTS */

    /**
     * Gets the subprojects declared relative to this project. Subprojects are ignored from the version number and
     * changelog generation.
     *
     * @return The declared subprojects of this path.
     */
    @Unmodifiable Collection<File> getSubprojects();


    /* REPOSITORY */

    /** Closes this GitVersion instance along with its Git repository (if it was opened). */
    @Override
    void close();


    /* SERIALIZATION */

    String toJson();

    interface Output extends Serializable {
        Info info();
        @Nullable String url();

        @Nullable String gitDirPath();
        @Nullable String rootPath();
        @Nullable String projectPath();

        List<String> includePaths();
        List<String> excludePaths();
        @Nullable String tagPrefix();
        List<String> filters();
        List<String> subprojectPaths();

        @Nullable Boolean hasUncommittedChanges();
    }
}
