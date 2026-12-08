/*
 * Copyright (c) Forge Development LLC
 * SPDX-License-Identifier: LGPL-2.1-only
 */
package net.minecraftforge.gitversion.gradle;

import org.gradle.api.Project;
import org.gradle.api.Task;
import org.gradle.api.artifacts.ProjectDependency;
import org.gradle.api.file.Directory;
import org.gradle.api.project.IsolatedProject;
import org.gradle.api.tasks.TaskProvider;

// NOTE: See GitVersion
public sealed interface GitVersionExtension extends GitVersion permits GitVersionExtensionInternal {
    String NAME = "gitversion";


    GitVersion of(ProjectDependency project);

    default GitVersion of(Project project) {
        return this.of(project.getIsolated());
    }

    default GitVersion of(IsolatedProject project) {
        return this.of(project.getProjectDirectory());
    }

    GitVersion of(Directory directory);


    /* TASKS */

    /**
     * Registers a {@code printProjectVersions} task that prints the computed version for the root project
     * and every subproject, so a maintainer can see per-project freshness at a glance.
     * <p>
     * Run {@code ./gradlew printProjectVersions} (or {@code -PpvHelp} for usage and a worked example).
     * <p>
     * <b>Not isolated-project compatible.</b> This is a debugging aid for verifying GitVersion setup;
     * it requires a full {@link Project} to enumerate subprojects and register the task.
     */
    TaskProvider<? extends Task> printProjectVersions();
}
