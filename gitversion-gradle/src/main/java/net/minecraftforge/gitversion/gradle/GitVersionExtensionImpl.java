/*
 * Copyright (c) Forge Development LLC
 * SPDX-License-Identifier: LGPL-2.1-only
 */
package net.minecraftforge.gitversion.gradle;

import net.minecraftforge.gradleutils.GenerateActionsWorkflow;
import org.gradle.api.Project;
import org.gradle.api.artifacts.ProjectDependency;
import org.gradle.api.artifacts.ResolvableConfiguration;
import org.gradle.api.attributes.Attribute;
import org.gradle.api.file.Directory;
import org.gradle.api.model.ObjectFactory;
import org.gradle.api.plugins.ExtensionAware;
import org.gradle.api.provider.Provider;
import org.gradle.api.tasks.TaskProvider;

import javax.inject.Inject;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

abstract class GitVersionExtensionImpl implements GitVersionExtensionInternal {
    private final GitVersionImpl instance;

    private boolean hasProject;

    private final GitVersionPlugin plugin;
    private final GitVersionProblems problems;

    // File-bridge for isolated-project safe data exchange between projects.
    private static final Attribute<String> FILE_TYPE = Attribute.of("net.minecraftforge.gitversion.file.type", String.class);
    private final Set<String> providedFiles = new HashSet<>();
    private final Map<String, Provider<ResolvableConfiguration>> consumers = new HashMap<>();

    // Lazy task caches to prevent double-registration.
    private TaskProvider<GitVersionReportData> versionReportData;
    private TaskProvider<PrintProjectVersions> printProjectVersions;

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

            this.provideFile("gitversionReport", this.getVersionReportData().flatMap(GitVersionReportData::getOutputFile));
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

    /* FILE BRIDGE */

    /// Expose a file (or file collection) as an outgoing artifact so another project can consume it
    /// via a resolvable configuration with the matching `FILE_TYPE` attribute.
    /// Isolated-projects safe: uses the standard Gradle outgoing-configuration mechanism.
    public void provideFile(String name, Object file) {
        if (this.providedFiles.contains(name))
            return;
        this.providedFiles.add(name);
        var project = this.getGradleProject();
        var cfgName = "gitversionProvider" + capitalize(name);
        var cfg = project.getConfigurations().consumable(cfgName, c ->
            c.attributes(attr -> attr.attribute(FILE_TYPE, name))
        );
        project.getArtifacts().add(cfg.getName(), file);
    }

    /// Create a resolvable configuration that pulls in a file exposed by another project's
    /// `provideFile`. Uses Gradle's variant-aware dependency resolution (attributes),
    /// so it is isolated-projects and configuration-cache safe.
    public Provider<ResolvableConfiguration> consumeFile(String name, Project project) {
        var cfgName = "consumer" + capitalize(project.getName()) + capitalize(name);
        return consumers.computeIfAbsent(cfgName, prefix -> {
            var projectRef = this.getGradleProject();
            var deps = projectRef.getConfigurations().dependencyScope(prefix + "Dependencies");
            var projectDep = projectRef.getDependencyFactory().create(project);
            projectRef.getDependencies().add(deps.getName(), projectDep);

            return projectRef.getConfigurations().resolvable(prefix, cfg -> {
                cfg.extendsFrom(deps.get());
                cfg.attributes(attr -> attr.attribute(FILE_TYPE, name));
            });
        });
    }

    private static String capitalize(String s) {
        if (s.isEmpty()) return s;
        return s.substring(0, 1).toUpperCase() + s.substring(1);
    }

    /* TASKS */

    /// Lazily creates and caches the `gitversionReportData` task for this project.
    TaskProvider<GitVersionReportData> getVersionReportData() {
        if (this.versionReportData == null) {
            var project = this.getGradleProject();
            this.versionReportData = project.getTasks().register("gitversionReportData", GitVersionReportData.class, task -> {
                task.getProjectPath().convention(project.getPath());
                task.getIsRoot().convention(project == project.getRootProject());
                task.getProjectVersion().convention(project.provider(() -> String.valueOf(project.getVersion())));
                task.getGitVersion().convention(this.instance);

                var outFile = project.getLayout().getBuildDirectory().file("reports/gitversion/gitversion-report.txt");
                task.getOutputFile().convention(outFile);
            });
        }
        return this.versionReportData;
    }

    @Override
    public TaskProvider<PrintProjectVersions> printProjectVersions() {
        if (this.printProjectVersions != null)
            return this.printProjectVersions;

        var project = this.getGradleProject();
        var root = project.getRootProject();

        this.printProjectVersions = project.getTasks().register("printProjectVersions", PrintProjectVersions.class, task -> {
            task.setDescription("Prints the git-computed version for the root project and every subproject. Use -PpvHelp for usage and a worked example. gitversion = <tag>.<offset>; offset 0 = the repo sits exactly on that project tag.");
            task.setGroup("git");
            task.getHelp().convention(project.hasProperty("pvHelp"));

            // Root's own data: direct reference to its own task's output.
            task.getDataFiles().from(this.getVersionReportData());
            // Sub-projects' data: pulled via variant-aware consumeFile resolution.
            for (var p : root.getAllprojects()) {
                if (p == project)
                    continue;
                task.getDataFiles().from(this.consumeFile("gitversionReport", p));
            }
        });

        return this.printProjectVersions;
    }

    /* IMPL DELEGATION */

    @Override
    public GitVersionImpl getInstance() {
        return this.instance;
    }
}
