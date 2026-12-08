/*
 * Copyright (c) Forge Development LLC
 * SPDX-License-Identifier: LGPL-2.1-only
 */
package net.minecraftforge.gitversion.gradle;

import org.gradle.api.DefaultTask;
import org.gradle.api.logging.Logger;
import org.gradle.api.provider.Provider;
import org.gradle.api.tasks.TaskAction;
import org.gradle.api.tasks.UntrackedTask;

import javax.inject.Inject;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Collectors;

/**
 * Prints the git-computed version of the root project and every subproject (at any depth), so a
 * maintainer can see per-project freshness at a glance.
 * <p>
 * The plugin only computes the {@code <tag>.<offset>} part of a version; a consuming build may
 * place a prefix in front of it (for example a platform version).
 */
@UntrackedTask(because = "Prints computed versions to the build log; it produces no outputs to cache.")
public abstract class PrintProjectVersions extends DefaultTask {

    @Inject
    public PrintProjectVersions() {
    }

    /**
     * One table row. Everything is resolvable at execution time without touching the {@link org.gradle.api.Project}.
     */
    static final class Row {
        final String name;
        final boolean root;
        final Provider<String> version;
        final GitVersion gitversion;

        Row(String name, boolean root, Provider<String> version, GitVersion gitversion) {
            this.name = name;
            this.root = root;
            this.version = version;
            this.gitversion = gitversion;
        }
    }

    private List<Row> rows = List.of();
    private boolean help;
    private Provider<String> rootVersion;

    void configure(List<Row> rows, boolean help, Provider<String> rootVersion) {
        this.rows = List.copyOf(rows);
        this.help = help;
        this.rootVersion = rootVersion;
    }

    @TaskAction
    public void print() {
        var log = this.getLogger();

        if (this.help) {
            help(log);
            return;
        }

        String rootVer;
        try {
            rootVer = this.rootVersion.get();
        } catch (Exception e) {
            rootVer = null;
        }

        var data = new ArrayList<Row>(this.rows);
        data.sort(Comparator.comparing(r -> r.name));

        var rows = new ArrayList<String[]>();
        var unseeded = new ArrayList<String[]>();
        for (var row : data) {
            var name = row.name;
            var prefix = "";
            try {
                var tagPrefix = row.gitversion.getTagPrefix().get();
                if (tagPrefix != null)
                    prefix = tagPrefix;

                var info = row.gitversion.getInfo().get();
                // Belt-and-braces: if gitversion still can't resolve it (all-zero EMPTY sentinel
                // = no commit found), treat it as untagged rather than a misleading 0.0.0.
                if ("00000000000000000000".equals(info.getCommit())) {
                    unseeded.add(new String[] { name, prefix });
                    rows.add(new String[] { name, "(not tagged yet)", "-", "-", "untagged" });
                    continue;
                }
                var versionStr = row.version.get();
                var published = !row.root && (rootVer != null) && !versionStr.equals(rootVer);
                rows.add(new String[] { name, versionStr, String.valueOf(info.getTag()), String.valueOf(info.getOffset()), published ? "yes" : "inherit" });
            } catch (Exception e) {
                unseeded.add(new String[] { name, prefix });
                rows.add(new String[] { name, "(not tagged yet)", "-", "-", "untagged" });
            }
        }

        var cols = new ArrayList<String[]>();
        cols.add(new String[] { "project", "version", "tag", "offset", "published" });
        cols.addAll(rows);
        var widths = new int[5];
        for (var row : cols)
            for (var c = 0; c < 5; c++)
                widths[c] = Math.max(widths[c], String.valueOf(row[c]).length());

        log.lifecycle("gitversion = <tag>.<offset>   (offset 0 = the repo sits exactly on that project tag)");
        log.lifecycle("");
        for (var row : cols) {
            var sb = new StringBuilder();
            for (var c = 0; c < 5; c++) {
                sb.append(padRight(String.valueOf(row[c]), widths[c]));
                if (c < 4)
                    sb.append("  ");
            }
            log.lifecycle(sb.toString());
        }

        long pubCount = rows.stream().filter(r -> "yes".equals(r[4])).count();
        var inheritRows = rows.stream().filter(r -> "inherit".equals(r[4])).collect(Collectors.toList());
        var inheritNames = inheritRows.stream().map(r -> r[0]).collect(Collectors.joining(", "));

        log.lifecycle("");
        var summary = pubCount + " published projects are versioned independently";
        if (!inheritRows.isEmpty())
            summary += "; " + inheritRows.size() + " inherit the root version (" + inheritNames + ")";
        log.lifecycle(summary);

        if (!unseeded.isEmpty()) {
            log.lifecycle("");
            log.lifecycle(unseeded.size() + " project(s) have no seed tag yet (shown as \"not tagged yet\" in the table). Start them by tagging:");
            for (var u : unseeded) {
                var pfx = (u[1] == null || u[1].isEmpty()) ? "" : u[1];
                log.lifecycle("  " + u[0] + "   git tag " + pfx + "<version> <commit>   (e.g.  git tag " + pfx + "1.0 HEAD)");
            }
            log.lifecycle("Anchor each at the commit to start from, then re-run printProjectVersions.");
        }
    }

    private static void help(Logger log) {
        log.lifecycle("printProjectVersions  -  show the git-computed version of the root project and every subproject.");
        log.lifecycle("");
        log.lifecycle("gitversion = <tag>.<offset>");
        log.lifecycle("  <tag>     the tag you created for that project (e.g. 1.0)");
        log.lifecycle("  <offset>  0 when the repo sits exactly on that tag; otherwise the number of");
        log.lifecycle("            commits that affect that project since its tag");
        log.lifecycle("");
        log.lifecycle("The version column shows each project's full version as the build sets it. A consuming");
        log.lifecycle("build may place a prefix in front of the gitversion (for example a platform version);");
        log.lifecycle("the plugin itself only computes the <tag>.<offset> part.");
        log.lifecycle("");
        log.lifecycle("Run it:");
        log.lifecycle("    ./gradlew printProjectVersions");
        log.lifecycle("");
        log.lifecycle("Example output (trimmed):");
        log.lifecycle("    project   version     tag    offset  published");
        log.lifecycle("    root      66.1.10     66.1   10      inherit");
        log.lifecycle("    core      1.0.2       1.0    2       yes");
        log.lifecycle("    language  3.0.3       3.0    3       yes");
        log.lifecycle("");
        log.lifecycle("  yes      = versioned independently (its own tag drives the version)");
        log.lifecycle("  inherit = takes the root version (not separately versioned)");
        log.lifecycle("");
        log.lifecycle("To move a project forward, tag it at the commit you want to anchor on, then re-run:");
        log.lifecycle("    git tag <prefix><version> <commit>     e.g.  git tag core-1.1 HEAD");
        log.lifecycle("The offset for that project resets to 0, and the root version bumps.");
    }

    private static String padRight(String s, int width) {
        if (s.length() >= width)
            return s;
        var sb = new StringBuilder(s);
        while (sb.length() < width)
            sb.append(' ');
        return sb.toString();
    }
}
