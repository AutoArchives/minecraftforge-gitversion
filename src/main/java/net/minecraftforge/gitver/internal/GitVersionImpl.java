/*
 * Copyright (c) Forge Development LLC
 * SPDX-License-Identifier: LGPL-2.1-only
 */
package net.minecraftforge.gitver.internal;

import net.minecraftforge.gitver.api.GitVersion;
import net.minecraftforge.gitver.api.GitVersionConfig;
import net.minecraftforge.gitver.api.GitVersionException;
import org.eclipse.jgit.api.Git;
import org.eclipse.jgit.api.errors.GitAPIException;
import org.eclipse.jgit.api.errors.RefNotFoundException;
import org.eclipse.jgit.lib.Constants;
import org.eclipse.jgit.lib.ObjectId;
import org.eclipse.jgit.lib.Repository;
import org.eclipse.jgit.revwalk.RevCommit;
import org.eclipse.jgit.util.StringUtils;
import org.jspecify.annotations.Nullable;
import org.jetbrains.annotations.Unmodifiable;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;

public final class GitVersionImpl implements GitVersionInternal {
    // Git
    private final boolean strict;
    private final @Nullable String commit;
    private Git git;
    private final Lazy<Info> info = Lazy.of(() -> this.calculateInfo(this::getSubprojectCommitCount));
    private final Lazy<String> url = Lazy.of(this::calculateUrl);
    private boolean closed = false;

    // Filesystem
    public final File gitDir;
    public final File root;
    public final File project;
    public final String localPath;

    // Config
    // NOTE: These are not calculated lazily because they are used in both info gen and changelog gen
    private final List<String> branches;
    private final List<File> includes;
    private final List<File> excludes;
    private final String tagPrefix;
    private final List<String> filters;
    private final List<File> subprojects;

    // Internal Config
    private final List<String> includesPaths;
    private final List<String> excludesPaths;
    private final List<String> subprojectPaths;

    private final Set<String> allIncludingPaths;
    private final Set<String> allExcludingPaths;

    public GitVersionImpl(File gitDir, File root, File project, GitVersionConfig config, boolean strict, @Nullable String commit) {
        this.strict = strict;
        this.commit = commit;

        this.gitDir = gitDir;
        this.root = root;
        if (!this.gitDir.exists())
            throw new GitVersionExceptionInternal("Root directory is not a git repository");

        this.project = project;
        if (this.project.compareTo(this.root) < 0)
            throw new IllegalArgumentException("Project directory must be (a subdirectory of) the root directory");

        try {
            config.validate(this.root);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Invalid configuration", e);
        }

        this.localPath = GitVersionInternal.super.getProjectPath();
        var projectConfig = Objects.requireNonNull(config.getProject(this.localPath));

        this.branches = List.of(projectConfig.getBranches());
        this.includesPaths = makePaths(this.includes = parsePaths(Arrays.asList(projectConfig.getIncludePaths()), false));
        this.excludesPaths = makePaths(this.excludes = parsePaths(Arrays.asList(projectConfig.getExcludePaths()), true));
        this.tagPrefix = this.makeTagPrefix(projectConfig.getTagPrefix());
        this.filters = this.makeFilters(projectConfig.getFilters());
        this.subprojectPaths = makePaths(this.subprojects = parsePaths(config.getAllProjects(), GitVersionConfig.Project::getPath, true));

        var allIncludingPaths = new HashSet<>(includesPaths);
        if (!this.localPath.isEmpty())
            allIncludingPaths.add(this.localPath);
        this.allIncludingPaths = allIncludingPaths;

        var allExcludingPaths = new HashSet<>(excludesPaths);
        // A project that counts its sub-projects (a snapshot/bundle, e.g. the Forge root) keeps them in scope.
        // Everyone else auto-excludes them, since they carry their own version.
        if (!projectConfig.isCountingSubprojects())
            allExcludingPaths.addAll(this.subprojectPaths);
        this.allExcludingPaths = allExcludingPaths;
    }

    /* VERSIONING */

    @Override
    public String get() {
        return this.getInfo().getVersion();
    }

    /* CHANGELOG */

    @Override
    public String generateChangelog(@Nullable String start, @Nullable String url, boolean plainText) throws GitVersionException {
        try {
            this.open();

            RevCommit from;
            if (StringUtils.isEmptyOrNull(start)) {
                var mergeBase = GitUtils.getMergeBaseCommit(this.git);
                from = mergeBase != null ? mergeBase : GitUtils.getFirstCommitInRepository(this.git);
            } else {
                var resolved = resolveChangelogAnchor(start);
                if (resolved != null) {
                    from = resolved;
                } else {
                    // The anchor tag does not exist. Warn and fall back to the last 150 commits so the
                    // changelog still builds instead of failing the whole build.
                    from = lastCommitOfLastN(150);
                }
            }

            if (from == null)
                throw new GitVersionExceptionInternal("Opened repository has no commits");

            var head = GitUtils.getHead(this.git);
            return GitChangelog.generateChangelogFromTo(this.git, Util.orElse(url, () -> GitUtils.buildProjectUrl(this.git)), plainText, from, head, this.tagPrefix, this.allIncludingPaths, this.allExcludingPaths);
        } catch (GitVersionException | GitAPIException | IOException e) {
            if (this.strict) throw new GitVersionExceptionInternal("Failed to generate the changelog", e);

            return "";
        }
    }

    /// Resolves a changelog anchor (a tag name or raw commit hash) to its commit.
    ///
    /// @param start the anchor ref.
    /// @return the resolved commit, or `null` if it could not be resolved (e.g. the tag does not
    ///     exist), in which case the caller should fall back.
    private @Nullable RevCommit resolveChangelogAnchor(String start) {
        try {
            var tags = GitUtils.getTagToCommitMap(this.git);
            String commitHash = tags.get(start);
            if (commitHash == null)
                commitHash = start; // not a tag; treat it as a raw commit hash
            return GitUtils.getCommitFromId(this.git, ObjectId.fromString(commitHash));
        } catch (Exception e) {
            // A missing tag (e.g. "fmlcore-66.0") makes ObjectId.fromString throw. Log and let the
            // caller fall back to the last N commits rather than failing the build.
            System.err.println("[gitversion] WARNING: changelog anchor '" + start
                + "' could not be resolved (" + e.getMessage()
                + "); building the changelog from the last 150 commits instead.");
            return null;
        }
    }

    /// Returns the oldest of the last `n` commits (i.e. the commit `n - 1` before HEAD), or
    /// `null` when the repository has fewer than one commit.
    ///
    /// @param n the number of most-recent commits to consider.
    private @Nullable RevCommit lastCommitOfLastN(int n) throws IOException, GitAPIException {
        var head = this.git.getRepository().resolve(Constants.HEAD);
        if (head == null)
            return null;
        var log = Util.toList(this.git.log().add(head).setMaxCount(n).call());
        return log.isEmpty() ? null : log.get(log.size() - 1);
    }


    /* INFO */

    @Override
    public GitVersion.Info getInfo() {
        return this.info.get();
    }

    @Override
    public @Nullable String getUrl() {
        var url = this.url.get();
        return url.isEmpty() ? null : url;
    }

    private ObjectId resolve(String ref) {
        try {
        	var ret = this.git.getRepository().resolve(ref);
        	if (ret == null)
        		throw new IllegalArgumentException("Unknown commit reference: " + ref);
        	return ret;
        } catch (IOException e) {
        	return Util.sneak(e);
        }
    }

    /** @see #info */
    private Info calculateInfo(CommitInfo.Provider commitCountProvider) {
        try {
            this.open();

            var commitId = resolve(this.commit == null ? Constants.HEAD : this.commit);

            var describedTag = Util.make(this.git.describe(), it -> {
                it.setTags(true);
                it.setLong(true);
                try {
                	it.setTarget(commitId);
                } catch (IOException e) {
                	Util.sneak(e);
                }

                try {
                    it.setMatch(this.tagPrefix + "[[:digit:]]**");

                    for (String filter : this.filters) {
                        if (filter.startsWith("!"))
                            it.setExclude(filter.substring(1));
                        else
                            it.setMatch(filter);
                    }
                } catch (Exception e) {
                    Util.sneak(e);
                }
            }).call();

            if (describedTag == null)
                throw new RefNotFoundException("Tag not found! A valid tag must include a digit! Tag prefix: %s, Filters: %s".formatted(!this.tagPrefix.isEmpty() ? this.tagPrefix : "NONE!", String.join(", ", this.filters)));

            var desc = Util.rsplit(describedTag, "-", 2);

            var head = this.git.getRepository().exactRef(Constants.HEAD);
            var longBranch = Util.make(() -> {
                if (!head.isSymbolic()) return null;

                var target = head.getTarget();
                return target != null ? target.getName() : null;
            }); // matches Repository.getFullBranch() but returning null when on a detached HEAD

            var tag = desc[0].substring(Util.indexOf(desc[0], Character::isDigit, 0));

            CommitInfo commitInfo;
            try {
                commitInfo = commitCountProvider.get(this.git, desc[0]);
            } catch (GitVersionException e) {
                if (this.strict) throw e;

                commitInfo = CommitInfo.NONE;
            }

            var offset = commitInfo.getAsString(desc[1]);
            var hash = desc[2]; // Technically this has a 'g' prefix but its been around for so long I don't really care
            var branch = longBranch != null ? Repository.shortenRefName(longBranch) : "HEAD";
            var commit = ObjectId.toString(commitId);
            var abbreviatedId = commitId.abbreviate(8).name();
            var commitTime = this.versionCommitTime(commitInfo, desc[0]);

            return Info.of(tag, offset, hash, branch, commit, abbreviatedId, commitTime, this.branches);
        } catch (Exception e) {
            if (this.strict) throw new GitVersionExceptionInternal("Failed to calculate version info", e);

            return Info.EMPTY;
        }
    }

    /// The committer time (epoch milliseconds) of the commit that defines the calculated version, from the
    /// tag's {@link CommitInfo}: the newest version-affecting commit, or the tag's own commit when the offset
    /// is zero (the tag defines the version then). Best-effort: `0` when it cannot be determined in non-strict
    /// mode, thrown in strict mode.
    private long versionCommitTime(CommitInfo commitInfo, String tag) {
        @Nullable RevCommit commit = commitInfo.lastCommit();

        if (commit == null) {
            try {
                var hash = GitUtils.getTagToCommitMap(this.git).get(tag);
                if (hash != null)
                    commit = GitUtils.getCommitFromId(this.git, ObjectId.fromString(hash));
            } catch (Exception e) {
                if (this.strict)
                    throw new GitVersionExceptionInternal("Failed to calculate the version commit time", e);
            }
        }

        return commit == null ? 0L : commit.getCommitTime() * 1000L;
    }

    /** @see #url */
    private String calculateUrl() {
        try {
            this.open();

            var url = GitUtils.buildProjectUrl(this.git);
            return url == null ? "" : url;
        } catch (Exception e) {
            return "";
        }
    }

    /** @see GitVersion.Info */
    public record Info(
        String getVersion,
        String getTag,
        String getOffset,
        String getHash,
        String getBranch,
        String getCommit,
        String getAbbreviatedId,
        long getTimestamp
    ) implements GitVersionInternal.Info {
        private static final Info EMPTY = new Info("0.0.0", "0.0", "0", "00000000", "master", "0000000000000000000000", "00000000", 0L);

        private static Info of(
            String tag,
            String offset,
            String hash,
            String branch,
            String commit,
            String abbreviatedId,
            long versionCommitTime,
            List<String> allowedBranches
        ) {
            var version = new StringBuilder().append(tag).append('.').append(offset);

            if (!allowedBranches.isEmpty()) {
                // branch is already non version friendly
                if (StringUtils.isEmptyOrNull(branch) || "HEAD".equals(branch) || !allowedBranches.contains(branch))
                    version.append('-').append(GitVersionInternal.Info.getBranch(branch, true));
            }

            return new Info(version.toString(), tag, offset, hash, branch, commit, abbreviatedId, versionCommitTime);
        }
    }


    /* FILTERING */

    @Override
    public String getTagPrefix() {
        return this.tagPrefix;
    }

    private String makeTagPrefix(String tagPrefix) {
        // String#isBlank in case a weird freak accident where the string has empty (space) characters
        if (StringUtils.isEmptyOrNull(tagPrefix) || tagPrefix.isBlank())
            return "";

        return !tagPrefix.endsWith("-") ? tagPrefix + "-" : tagPrefix;
    }

    @Override
    public @Unmodifiable Collection<String> getBranches() {
        return this.branches;
    }

    @Override
    public @Unmodifiable Collection<String> getFilters() {
        return this.filters;
    }

    private @Unmodifiable List<String> makeFilters(String... filters) {
        var list = new ArrayList<String>(filters.length);
        for (var s : filters) {
            if (s.length() > (s.startsWith("!") ? 1 : 0))
                list.add(s);
        }
        return Collections.unmodifiableList(list);
    }


    /* FILE SYSTEM */

    @Override
    public File getGitDir() {
        return this.gitDir;
    }

    @Override
    public File getRoot() {
        return this.root;
    }

    @Override
    public File getProject() {
        return this.project;
    }

    @Override
    public String getProjectPath() {
        return this.localPath;
    }

    private @Unmodifiable List<File> parsePaths(Collection<String> paths, boolean removeParents) {
        return parsePaths(paths, Function.identity(), removeParents);
    }

    private @Unmodifiable <T> List<File> parsePaths(Collection<T> paths, Function<T, String> mapper, boolean removeParents) {
        var ret = new ArrayList<File>(paths.size());
        for (var o : paths) {
            var p = mapper.apply(o);

            var file = new File(this.root, p).getAbsoluteFile();

            if (removeParents) {
                var path = GitUtils.getRelativePath(this.project, file);
                if (path.isEmpty() || path.startsWith("../") || path.equals("..") || path.equals(".")) continue;
            }

            ret.add(file);
        }
        return Collections.unmodifiableList(ret);
    }

    private @Unmodifiable List<String> makePaths(Collection<? extends File> files) {
        var ret = new ArrayList<String>(files.size());
        for (var file : files) {
            var path = GitUtils.getRelativePath(this.getRoot(), file);
            if (path.isBlank()) continue;

            ret.add(path);
        }
        return Collections.unmodifiableList(ret);
    }


    /* MANUAL PATHS */

    @Override
    public @Unmodifiable Collection<File> getIncludes() {
        return this.includes;
    }

    @Override
    public @Unmodifiable Collection<File> getExcludes() {
        return this.excludes;
    }

    @Override
    public @Unmodifiable Collection<String> getIncludesPaths() {
        return this.includesPaths;
    }

    @Override
    public @Unmodifiable Collection<String> getExcludesPaths() {
        return this.excludesPaths;
    }


    /* SUBPROJECTS */

    @Override
    public @Unmodifiable Collection<File> getSubprojects() {
        return this.subprojects;
    }

    /** The default implementation of {@link CommitInfo.Provider}: a single filtered walk that yields both the commit count and the version-defining commit */
    private CommitInfo getSubprojectCommitCount(Git git, String tag) {
        try {
        	var end = resolve(this.commit == null ? Constants.HEAD : this.commit);
            return GitUtils.countCommits(git, tag, end, this.tagPrefix, this.allIncludingPaths, this.allExcludingPaths);
        } catch (GitAPIException | IOException e) {
            throw new GitVersionExceptionInternal("Failed to count commits with the following parameters: Tag %s, Include Paths [%s], Exclude Paths [%s]".formatted(tag, String.join(", ", this.allIncludingPaths), String.join(", ", this.allExcludingPaths)));
        }
    }

    @Override
    public @Unmodifiable Collection<String> getSubprojectPaths() {
        return this.subprojectPaths;
    }


    /* WORKING TREE */

    @Override
    public boolean hasUncommittedChanges() {
        this.open();
        if (this.git == null) return false;

        try {
            var status = this.git.status().call();
            var changes = new HashSet<String>(status.getUncommittedChanges());
            changes.addAll(status.getUntracked());
            for (var path : changes)
                if (this.pathAffectsVersion(path))
                    return true;
        } catch (Exception e) {
            // Unreadable repository or working tree: treat as "no changes"
        }
        return false;
    }

    /**
     * Whether a root-relative, slash-separated path is inside the versioned scope of this GitVersion:
     * under one of the {@linkplain #allIncludingPaths include} paths (any path, if none are declared)
     * and under none of the {@linkplain #allExcludingPaths exclude} paths. Excludes win.
     */
    private boolean pathAffectsVersion(String path) {
        for (var exclude : this.allExcludingPaths)
            if (path.equals(exclude) || path.startsWith(exclude + "/"))
                return false;
        if (this.allIncludingPaths.isEmpty())
            return true;
        for (var include : this.allIncludingPaths)
            if (path.equals(include) || path.startsWith(include + "/"))
                return true;
        return false;
    }


    /* REPOSITORY */

    /** Opens the Git repository. */
    private void open() {
        if (this.git != null) return;
        if (this.closed) throw new GitVersionExceptionInternal("GitVersion is closed!");

        try {
            // In a git worktree, .git is a file (gitdir: <mainrepo>/.git/worktrees/<name>),
            // and JGit's Git.open does not accept the gitfile itself — open the working-tree root instead.
            this.git = Git.open(this.gitDir.isFile() ? this.gitDir.getParentFile() : this.gitDir);
        } catch (IOException e) {
            this.close();
            throw new GitVersionExceptionInternal("Failed to open Git repository", e);
        }
    }

    @Override
    public void close() {
        this.closed = true;
        if (this.git == null) return;

        this.git.close();
        this.git = null;
    }


    /* EMPTY */

    public static GitVersion empty(@Nullable File project) {
        return new Empty(project);
    }

    public record Empty(@Nullable File project) implements GitVersionInternal {
        @Override
        public String get() {
            return "0.0.0";
        }

        @Override
        public String generateChangelog(@Nullable String start, @Nullable String url, boolean plainText) throws GitVersionException {
            throw new GitVersionExceptionInternal("Cannot generate a changelog without a repository");
        }

        @Override
        public Info getInfo() throws GitVersionException {
            return GitVersionImpl.Info.EMPTY;
        }

        @Override
        public @Nullable String getUrl() {
            return null;
        }

        @Override
        public boolean hasUncommittedChanges() {
            return false;
        }

        @Override
        public String getTagPrefix() {
            throw new GitVersionExceptionInternal("Cannot get tag prefix from an empty repository");
        }

        @Override
        public @Unmodifiable Collection<String> getFilters() {
            throw new GitVersionExceptionInternal("Cannot get filters from an empty repository");
        }

        @Override
        public File getGitDir() {
            throw new GitVersionExceptionInternal("Cannot get git directory from an empty repository");
        }

        @Override
        public File getRoot() {
            throw new GitVersionExceptionInternal("Cannot get root directory from an empty repository");
        }

        @Override
        public File getProject() {
            if (this.project != null)
                return this.project;

            throw new GitVersionExceptionInternal("Cannot get project directory without a project");
        }

        @Override
        public @Unmodifiable Collection<String> getBranches() {
            throw new GitVersionExceptionInternal("Cannot get allowed branches from an empty repository");
        }

        @Override public @Unmodifiable Collection<File> getIncludes() {
            throw new GitVersionExceptionInternal("Cannot get include paths from an empty repository");
        }

        @Override public @Unmodifiable Collection<File> getExcludes() {
            throw new GitVersionExceptionInternal("Cannot get exclude paths from an empty repository");
        }

        @Override
        public @Unmodifiable Collection<String> getIncludesPaths() {
            throw new GitVersionExceptionInternal("Cannot get include paths from an empty repository");
        }

        @Override
        public @Unmodifiable Collection<String> getExcludesPaths() {
            throw new GitVersionExceptionInternal("Cannot get exclude paths from an empty repository");
        }

        @Override
        public @Unmodifiable Collection<File> getSubprojects() {
            throw new GitVersionExceptionInternal("Cannot get subprojects from an empty repository");
        }

        @Override
        public Collection<String> getSubprojectPaths() {
            throw new GitVersionExceptionInternal("Cannot get subprojects from an empty repository");
        }

        @Override
        public void close() { }
    }
}
