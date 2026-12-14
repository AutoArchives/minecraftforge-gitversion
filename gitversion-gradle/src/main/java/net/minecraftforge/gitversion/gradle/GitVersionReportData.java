/*
 * Copyright (c) Forge Development LLC
 * SPDX-License-Identifier: LGPL-2.1-only
 */
package net.minecraftforge.gitversion.gradle;

import org.gradle.api.DefaultTask;
import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.provider.Property;
import org.gradle.api.tasks.Input;
import org.gradle.api.tasks.Internal;
import org.gradle.api.tasks.OutputFile;
import org.gradle.api.tasks.TaskAction;
import org.gradle.api.tasks.UntrackedTask;

import javax.inject.Inject;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/// Writes this project's git-version data (name, version, tag, offset, isRoot, tagPrefix) to a file.
/// The file is exposed as an outgoing artifact (via `GitVersionExtensionImpl.provideFile`) so
/// the root's `printProjectVersions` task can aggregate every project's rows without touching
/// any other project's task graph at execution time.
///
/// Isolated-projects and configuration-cache safe: the `GitVersion` object is a serializable
/// `ValueSource` (resolves at execution time), and the project's version / path / isRoot are
/// simple serializable properties captured at configuration time.
@UntrackedTask(because = "Its single output is a report-data file consumed by the root's "
    + "printProjectVersions task; the content is derived from git at execution time "
    + "and is not meant to be cached or tracked.")
public abstract class GitVersionReportData extends DefaultTask {

    @Input
    public abstract Property<String> getProjectPath();

    @Input
    public abstract Property<Boolean> getIsRoot();

    @Input
    public abstract Property<String> getProjectVersion();

    @Internal
    public abstract Property<GitVersion> getGitVersion();

    @OutputFile
    public abstract RegularFileProperty getOutputFile();

    @Inject
    public GitVersionReportData() {
        this.setGroup("git");
        this.setDescription("Writes this project's git-version data to a file for the root's printProjectVersions task.");
    }

    @TaskAction
    public void generate() throws IOException {
        var gv = this.getGitVersion().get();
        var name = this.getProjectPath().get();
        var isRoot = this.getIsRoot().get();
        var version = this.getProjectVersion().get();

        String tag = "-";
        String offset = "-";
        String tagPrefix = "";
        boolean unseeded = false;

        try {
            var info = gv.getInfo().get();
            if ("00000000000000000000".equals(info.getCommit())) {
                unseeded = true;
            } else {
                tag = String.valueOf(info.getTag());
                offset = String.valueOf(info.getOffset());
            }
        } catch (Exception e) {
            unseeded = true;
        }

        try {
            var tp = gv.getTagPrefix().get();
            if (tp != null)
                tagPrefix = tp;
        } catch (Exception e) {
            // tag prefix not available
        }

        var table = new MarkdownTable("project", "isRoot", "version", "tag", "offset", "tagPrefix", "unseeded");
        table.addRow(name, isRoot ? "true" : "false", version, tag, offset, tagPrefix, unseeded ? "true" : "false");

        var outFile = this.getOutputFile().get().getAsFile();
        var parent = outFile.getParentFile();
        if (parent != null && !parent.exists())
            parent.mkdirs();

        Files.writeString(outFile.toPath(), table.render(), StandardCharsets.UTF_8);
    }
}
