/*
 * Copyright (c) Forge Development LLC
 * SPDX-License-Identifier: LGPL-2.1-only
 */
package net.minecraftforge.gitver.internal;

import net.minecraftforge.gitver.api.GitVersionConfig;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.NullUnmarked;
import org.jspecify.annotations.Nullable;
import org.tomlj.Toml;
import org.tomlj.TomlParseResult;
import org.tomlj.TomlTable;
import org.tomlj.TomlVersion;

import java.io.File;
import java.io.IOException;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Predicate;
import java.util.function.Supplier;

public record GitVersionConfigImpl(
    Map<String, GitVersionConfig.Project> projects,
    @Override List<? extends RuntimeException> errors
) implements GitVersionConfigInternal {
    static final GitVersionConfig EMPTY = new Empty();

    @Override
    public GitVersionConfig.@Nullable Project getProject(@Nullable String path) {
        return this.projects.get(path);
    }

    @Override
    public Collection<GitVersionConfig.Project> getAllProjects() {
        return this.projects.values();
    }

    @Override
    public void validate(File root) {
        for (var path : this.projects.keySet()) {
            if (!path.isEmpty() && !new File(root, path).exists())
                throw new IllegalArgumentException("Subproject path '%s' does not exist. Specify it explicitly in the config if necessary.".formatted(path));
        }
    }

    public static GitVersionConfig parse(@Nullable File config) throws IOException {
        if (config == null || !config.exists()) return EMPTY;

        var toml = Toml.parse(config.toPath(), TomlVersion.V1_0_0);
        var keys = toml.keySet();
        if (keys.contains(""))
            throw new IllegalArgumentException("Config file cannot have a table with an empty string ([\"\"]), use [root] instead.");

        // The shared include/exclude declared in [root] apply to every non-root project so the shared build
        // inputs do not have to be repeated in each section. A project's own include/exclude are additive on
        // top of the shared lists; the root itself keeps "count everything except exclude" (empty include).
        var root = toml.getTableOrEmpty("root");
        var sharedInclude = ProjectImpl.getStringArray(root, "shared-include");
        var sharedExclude = ProjectImpl.getStringArray(root, "shared-exclude");
        var sharedTag = ProjectImpl.getBoolean(root, "shared-tag");
        var rootTagPrefix = ProjectImpl.getString(root, "tag");

        var projects = new HashMap<String, GitVersionConfig.Project>(keys.size() + 1);
        projects.put("", ProjectImpl.parse(toml));
        for (var key : keys) {
            if ("root".equals(key) || !toml.isTable(key)) continue;

            //noinspection DataFlowIssue - checked by TomlTable#isTable
            var project = ProjectImpl.parse(key, toml.getTable(key), sharedInclude, sharedExclude, sharedTag, rootTagPrefix);
            projects.put(project.getPath(), project);
        }

        return new GitVersionConfigImpl(projects, toml.errors());
    }

    public record ProjectImpl(
        @Override String getPath,
        @Override String[] getBranches,
        @Override String[] getIncludePaths,
        @Override String[] getExcludePaths,
        @Override String getTagPrefix,
        @Override String[] getFilters,
        @Override boolean isCountingSubprojects
    ) implements GitVersionConfigInternal.Project {
        private static final ProjectImpl DEFAULT_ROOT = new ProjectImpl("", new String[0], new String[0], new String[0], "", new String[0], true);
        private static final List<GitVersionConfig.Project> DEFAULT_ROOT_LIST = List.of(DEFAULT_ROOT);

        private static String getString(TomlTable table, String key) {
            return Objects.requireNonNullElse(table.getString(key), "");
        }

        private static String getString(TomlTable table, String key, Supplier<String> orElse) {
            return Objects.requireNonNullElseGet(table.getString(key), orElse);
        }

        private static boolean getBoolean(TomlTable table, String key) {
            return Boolean.TRUE.equals(table.getBoolean(key));
        }

        private static boolean getBoolean(TomlTable table, String key, boolean orElse) {
            var value = table.getBoolean(key);
            return value != null ? value : orElse;
        }

        private static String[] getStringArray(TomlTable table, String key) {
            return table.getArrayOrEmpty(key).toList().stream().map(String.class::cast).filter(Predicate.not(String::isBlank)).toArray(String[]::new);
        }

        private static String[] concat(String[] a, String[] b) {
            if (a.length == 0) return b;
            if (b.length == 0) return a;
            var result = new String[a.length + b.length];
            System.arraycopy(a, 0, result, 0, a.length);
            System.arraycopy(b, 0, result, a.length, b.length);
            return result;
        }

        private static GitVersionConfig.Project parse(TomlParseResult toml) {
            var root = toml.getTableOrEmpty("root");
            if (root.isEmpty()) return DEFAULT_ROOT;

            var allowedBranches = getStringArray(root, "branches");
            var includePaths = getStringArray(root, "include");
            var excludePaths = getStringArray(root, "exclude");
            var tagPrefix = getString(root, "tag");
            var filters = getStringArray(root, "filters");
            // The root does not count its subprojects by default (they each carry their own version).
            // An "aggregator" root (e.g. the Forge installer) opts in with count_subprojects = true.
            var countingSubprojects = getBoolean(root, "count_subprojects");
            return new ProjectImpl("", allowedBranches, includePaths, excludePaths, tagPrefix, filters, countingSubprojects);
        }

        private static GitVersionConfig.Project parse(String key, TomlTable table, String[] sharedInclude, String[] sharedExclude, boolean sharedTag, String rootTagPrefix) {
            var project = Objects.requireNonNullElse(table.getString("path"), key);
            var allowedBranches = getStringArray(table, "branches");
            // A project's own include/exclude are additive on top of the shared lists from [root].
            var includePaths = concat(sharedInclude, getStringArray(table, "include"));
            var excludePaths = concat(sharedExclude, getStringArray(table, "exclude"));
            // When shared-tag is enabled, sub-projects without an explicit tag inherit the root's tag prefix
            // so they share the same base version. A sub-project that declares its own tag is respected.
            // Each project still counts its own file changes for the 3rd octet.
            var explicitTag = table.getString("tag");
            var tagPrefix = explicitTag != null
                ? explicitTag
                : sharedTag ? rootTagPrefix : project.replace("/", "-");
            var filters = getStringArray(table, "filters");
            var countingSubprojects = getBoolean(table, "count_subprojects");
            return new ProjectImpl(project, allowedBranches, includePaths, excludePaths, tagPrefix, filters, countingSubprojects);
        }

        @Override
        public boolean equals(Object o) {
            return this == o || o instanceof ProjectImpl p && Objects.equals(this.getPath, p.getPath);
        }

        @Override
        public int hashCode() {
            return Objects.hashCode(this.getPath);
        }
    }

    @NullUnmarked
    public static final class Empty implements GitVersionConfigInternal {
        private Empty() { }

        @Override
        public @Nullable Project getProject(@Nullable String path) {
            return path != null && path.isEmpty() ? ProjectImpl.DEFAULT_ROOT : null;
        }

        @Override
        public @NonNull Collection<GitVersionConfig.Project> getAllProjects() {
            return ProjectImpl.DEFAULT_ROOT_LIST;
        }

        @Override
        public void validate(File root) { }

        @Override
        public @NonNull List<? extends RuntimeException> errors() {
            return List.of();
        }
    }
}
