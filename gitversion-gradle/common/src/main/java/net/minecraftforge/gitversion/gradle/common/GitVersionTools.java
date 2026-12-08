/*
 * Copyright (c) Forge Development LLC
 * SPDX-License-Identifier: LGPL-2.1-only
 */
package net.minecraftforge.gitversion.gradle.common;

import net.minecraftforge.gradleutils.shared.Tool;
import org.jetbrains.annotations.ApiStatus;

@ApiStatus.Internal
public final class GitVersionTools {
    public static final Tool GITVERSION = Tool.ofForge("gitversion", "net.minecraftforge:gitversion:0.9.3:fatjar", 17);
}
