/*
 * Copyright (c) Forge Development LLC
 * SPDX-License-Identifier: LGPL-2.1-only
 */
package net.minecraftforge.gitversion.gradle;

import org.gradle.api.DefaultTask;
import org.gradle.api.file.ConfigurableFileCollection;
import org.gradle.api.logging.Logger;
import org.gradle.api.provider.Property;
import org.gradle.api.tasks.Input;
import org.gradle.api.tasks.InputFiles;
import org.gradle.api.tasks.PathSensitive;
import org.gradle.api.tasks.PathSensitivity;
import org.gradle.api.tasks.TaskAction;
import org.gradle.api.tasks.UntrackedTask;

import javax.inject.Inject;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Collectors;

/// Prints the git-computed version of the root project and every subproject (at any depth), so a
/// maintainer can see per-project freshness at a glance.
///
/// The plugin only computes the `<tag>.<offset>` part of a version; a consuming build may
/// place a prefix in front of it (for example a platform version).
///
/// Isolated-projects and configuration-cache safe: the version data for each project is exchanged
/// as a file through the `provideFile`/`consumeFile` outgoing-configuration bridge, so
/// this task never touches another project's task graph at execution time.
@UntrackedTask(because = "Prints computed versions to the build log; it produces no outputs to cache.")
public abstract class PrintProjectVersions extends DefaultTask {

    @Inject
    public PrintProjectVersions() {
    }

    @InputFiles
    @PathSensitive(PathSensitivity.NONE)
    public abstract ConfigurableFileCollection getDataFiles();

    @Input
    public abstract Property<Boolean> getHelp();

    @TaskAction
    public void print() throws IOException {
        var log = this.getLogger();

        if (this.getHelp().get()) {
            help(log);
            return;
        }

        // Read all the data files and build the table rows.
        var rows = new ArrayList<RowData>();
        for (var file : this.getDataFiles()) {
            var row = readRow(file);
            if (row != null)
                rows.add(row);
        }

        if (rows.isEmpty()) {
            log.lifecycle("printProjectVersions: no project version data found");
            return;
        }

        // Sort by name for stable output.
        rows.sort(Comparator.comparing(r -> r.name));

        // Determine the root version for the "published" column.
        String rootVer = null;
        for (var row : rows) {
            if (row.isRoot) {
                rootVer = row.version;
                break;
            }
        }
        final String finalRootVer = rootVer;

        // Build the table.
        var table = new MarkdownTable("project", "version", "tag", "offset", "published");
        var unseeded = new ArrayList<String[]>();

        for (var row : rows) {
            var name = row.isRoot ? "root" : row.name;
            if (row.unseeded) {
                unseeded.add(new String[] { name, row.tagPrefix });
                table.addRow(name, "(not tagged yet)", "-", "-", "untagged");
                continue;
            }
            var published = !row.isRoot && (rootVer != null) && !row.version.equals(rootVer);
            table.addRow(name, row.version, row.tag, row.offset, published ? "yes" : "inherit");
        }

        log.lifecycle("gitversion = <tag>.<offset>   (offset 0 = the repo sits exactly on that project tag)");
        log.lifecycle("");
        log.lifecycle(table.render());

        // Summary.
        long pubCount = rows.stream().filter(r -> !r.isRoot && !r.unseeded && finalRootVer != null && !r.version.equals(finalRootVer)).count();
        var inheritRows = rows.stream().filter(r -> !r.isRoot && !r.unseeded && (finalRootVer == null || r.version.equals(finalRootVer))).collect(Collectors.toList());
        var inheritNames = inheritRows.stream().map(r -> r.name).collect(Collectors.joining(", "));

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

    /// Reads a single project's report-data file and parses its markdown table row.
    private static RowData readRow(File file) throws IOException {
        if (!file.exists())
            return null;
        var content = Files.readString(file.toPath(), StandardCharsets.UTF_8);
        var rows = MarkdownTable.parse(content);
        if (rows.isEmpty())
            return null;
        var cells = rows.get(0);
        if (cells.length < 7)
            return null;
        return new RowData(
            cells[0],
            "true".equals(cells[1]),
            cells[2],
            cells[3],
            cells[4],
            cells[5],
            "true".equals(cells[6])
        );
    }

    /// One parsed row from a data file.
    private static final class RowData {
        final String name;
        final boolean isRoot;
        final String version;
        final String tag;
        final String offset;
        final String tagPrefix;
        final boolean unseeded;

        RowData(String name, boolean isRoot, String version, String tag, String offset, String tagPrefix, boolean unseeded) {
            this.name = name;
            this.isRoot = isRoot;
            this.version = version;
            this.tag = tag;
            this.offset = offset;
            this.tagPrefix = tagPrefix;
            this.unseeded = unseeded;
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
}
