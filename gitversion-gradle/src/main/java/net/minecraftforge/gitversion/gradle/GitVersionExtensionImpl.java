/*
 * Copyright (c) Forge Development LLC
 * SPDX-License-Identifier: LGPL-2.1-only
 */
package net.minecraftforge.gitversion.gradle;

import net.minecraftforge.gradleutils.GenerateActionsWorkflow;
import org.gradle.api.Project;
import org.gradle.api.artifacts.ProjectDependency;
import org.gradle.api.file.Directory;
import org.gradle.api.model.ObjectFactory;
import org.gradle.api.plugins.ExtensionAware;
import org.gradle.api.tasks.TaskProvider;

import javax.inject.Inject;
import java.util.ArrayList;

abstract class GitVersionExtensionImpl implements GitVersionExtensionInternal {
    private final GitVersionImpl instance;

    private boolean hasProject;

    private final GitVersionPlugin plugin;
    private final GitVersionProblems problems;

    protected abstract @Inject Project getGradleProject();

    protected abstract @Inject ObjectFactory getObjects();

    @Inject
    public GitVersionExtensionImpl(GitVersionPlugin plugin, ExtensionAware target, Directory projectDirectory) {
        this.plugin = plugin;
        this.problems = getObjects().newInstance(GitVersionProblems.class);
        this.instance = (GitVersionImpl) this.of(projectDirectory);

        if (target instanceof Project project) {
            project.getPluginManager().withPlugin("net.minecraftforge.gradleutils", appliedPlugin -> {
                try {
                    // GradleUtilsIntegration includes symbols from GradleUtils that may or may not be properly loaded in the classpath.
                    // Gradle plugin loading has a quirk where plugins cannot access the classpath of plugins loaded after itself.
                    // Keeping this code in another class prevents Gradle's class verifier from causing a crash when loading this plugin.
                    GradleUtilsIntegration.apply(appliedPlugin, project, this, this.instance);
                } catch (Throwable e) {
                    problems.reportGradleUtilsActionsWorkflowConfigureFailure(project, e);
                }
            });
        }
    }

    @Override
    public GitVersion of(ProjectDependency project) {
        return this.of(getGradleProject().project(project.getPath()));
    }

    @Override
    public GitVersion of(Directory directory) {
        return getObjects().newInstance(GitVersionImpl.class, this.plugin, directory);
    }


    /* TASKS */

    @Override
    public TaskProvider<PrintProjectVersions> printProjectVersions() {
        var project = this.getGradleProject();
        var root = project.getRootProject();

        var rows = new ArrayList<PrintProjectVersions.Row>();
        for (var p : root.getAllprojects()) {
            var isRoot = (p == root);
            rows.add(new PrintProjectVersions.Row(
                isRoot ? "root" : p.getPath(),
                isRoot,
                p.provider(() -> String.valueOf(p.getVersion())),
                this.of(p)));
        }

        return project.getTasks().register("printProjectVersions", PrintProjectVersions.class, task -> {
            task.setDescription("Prints the git-computed version for the root project and every subproject. Use -PpvHelp for usage and a worked example. gitversion = <tag>.<offset>; offset 0 = the repo sits exactly on that project tag.");
            task.setGroup("git");
            task.configure(rows, project.hasProperty("pvHelp"),
                root.provider(() -> String.valueOf(root.getVersion())));
        });
    }

    /* IMPL DELEGATION */

    @Override
    public GitVersionImpl getInstance() {
        return this.instance;
    }
}
