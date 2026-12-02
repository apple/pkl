/*
 * Copyright © 2024-2026 Apple Inc. and the Pkl project authors. All rights reserved.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package org.pkl.gradle;

import java.io.File;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import org.gradle.api.GradleException;
import org.gradle.api.NamedDomainObjectContainer;
import org.gradle.api.Plugin;
import org.gradle.api.Project;
import org.gradle.api.Transformer;
import org.gradle.api.file.ProjectLayout;
import org.gradle.api.file.SourceDirectorySet;
import org.gradle.api.provider.Provider;
import org.gradle.api.provider.ProviderFactory;
import org.gradle.api.tasks.SourceSet;
import org.gradle.api.tasks.SourceSetContainer;
import org.gradle.api.tasks.TaskProvider;
import org.gradle.language.base.plugins.LifecycleBasePlugin;
import org.gradle.plugins.ide.idea.model.IdeaModel;
import org.gradle.util.GradleVersion;
import org.jspecify.annotations.Nullable;
import org.pkl.cli.CliEvaluatorOptions;
import org.pkl.core.OutputFormat;
import org.pkl.core.util.IoUtils;
import org.pkl.gradle.spec.AnalyzeImportsSpec;
import org.pkl.gradle.spec.BasePklSpec;
import org.pkl.gradle.spec.CodeGenSpec;
import org.pkl.gradle.spec.EvalSpec;
import org.pkl.gradle.spec.JavaCodeGenSpec;
import org.pkl.gradle.spec.KotlinCodeGenSpec;
import org.pkl.gradle.spec.ModulesSpec;
import org.pkl.gradle.spec.PkldocSpec;
import org.pkl.gradle.spec.ProjectPackageSpec;
import org.pkl.gradle.spec.ProjectResolveSpec;
import org.pkl.gradle.spec.TestSpec;
import org.pkl.gradle.task.AnalyzeImportsTask;
import org.pkl.gradle.task.BasePklTask;
import org.pkl.gradle.task.CodeGenTask;
import org.pkl.gradle.task.EvalTask;
import org.pkl.gradle.task.JavaCodeGenTask;
import org.pkl.gradle.task.KotlinCodeGenTask;
import org.pkl.gradle.task.ModulesTask;
import org.pkl.gradle.task.PkldocTask;
import org.pkl.gradle.task.ProjectPackageTask;
import org.pkl.gradle.task.ProjectResolveTask;
import org.pkl.gradle.task.TestTask;
import org.pkl.gradle.utils.PluginUtils;

@SuppressWarnings("unused")
public class PklPlugin implements Plugin<Project> {

  private static final String MIN_GRADLE_VERSION = "8.2";

  /** Gradle task group for code generation tasks. */
  public static final String CODEGEN_GROUP = "codegen";

  /** Gradle task group for documentation tasks. */
  public static final String DOCUMENTATION_GROUP = "documentation";

  @Override
  public void apply(Project project) {

    if (GradleVersion.current().compareTo(GradleVersion.version(MIN_GRADLE_VERSION)) < 0) {
      throw new GradleException(
          String.format("Plugin `org.pkl` requires Gradle %s or higher.", MIN_GRADLE_VERSION));
    }

    var extension = project.getExtensions().create("pkl", PklExtension.class);
    configureExtension(project, extension);
  }

  private void configureExtension(Project project, PklExtension extension) {
    configureEvalTasks(project, extension.getEvaluators());
    configureJavaCodeGenTasks(project, extension.getJavaCodeGenerators());
    configureKotlinCodeGenTasks(project, extension.getKotlinCodeGenerators());
    configurePkldocTasks(project, extension.getPkldocGenerators());
    configureTestTasks(project, extension.getTests());
    configureProjectPackageTasks(project, extension.getProject().getPackagers());
    configureProjectResolveTasks(project, extension.getProject().getResolvers());
    configureAnalyzeImportsTasks(project, extension.getAnalyzers().getImports());
  }

  private void configureProjectPackageTasks(
      Project project, NamedDomainObjectContainer<ProjectPackageSpec> specs) {
    specs.all(
        spec -> {
          configureBaseSpec(project, spec);
          spec.getOutputPath()
              .convention(project.getLayout().getBuildDirectory().dir("generated/pkl/packages"));
          spec.getOverwrite().convention(false);
          var packageTask = createTask(project, ProjectPackageTask.class, spec);
          packageTask.configure(
              task -> {
                task.getProjectDirectories().from(spec.getProjectDirectories());
                task.getOutputPath().set(spec.getOutputPath());
                task.getSkipPublishCheck().set(spec.getSkipPublishCheck());
                task.getInstall().set(spec.getInstall());
                task.getJunitReportsDir().set(spec.getJunitReportsDir());
                task.getOverwrite().set(spec.getOverwrite());
                task.getTestReporter().set(spec.getTestReporter());
              });
          project
              .getPluginManager()
              .withPlugin(
                  "base",
                  appliedPlugin ->
                      project
                          .getTasks()
                          .named(
                              LifecycleBasePlugin.BUILD_TASK_NAME,
                              it -> it.dependsOn(packageTask)));
        });
  }

  private void configureProjectResolveTasks(
      Project project, NamedDomainObjectContainer<ProjectResolveSpec> specs) {
    specs.all(
        spec -> {
          configureBaseSpec(project, spec);
          var resolveTask = createTask(project, ProjectResolveTask.class, spec);
          resolveTask.configure(
              task -> task.getProjectDirectories().from(spec.getProjectDirectories()));
        });
  }

  private void configureAnalyzeImportsTasks(
      Project project, NamedDomainObjectContainer<AnalyzeImportsSpec> specs) {
    specs.all(
        spec -> {
          configureBaseSpec(project, spec);
          spec.getOutputFormat().convention(OutputFormat.PCF.toString());
          var analyzeImportsTask = createTask(project, AnalyzeImportsTask.class, spec);
          var layout = project.getLayout();
          var providers = project.getProviders();
          analyzeImportsTask.configure(
              task -> {
                task.getOutputFormat().set(spec.getOutputFormat());
                task.getOutputFile().set(spec.getOutputFile());
                configureModulesTask(layout, providers, task, spec, null, null);
              });
        });
  }

  private void configureEvalTasks(Project project, NamedDomainObjectContainer<EvalSpec> specs) {
    specs.all(
        spec -> {
          configureBaseSpec(project, spec);
          spec.getOutputFile()
              .convention(
                  project
                      .getLayout()
                      .getProjectDirectory()
                      // %{moduleDir} is resolved relatively to the working directory,
                      // and the working directory is set to the project directory,
                      // so this path works correctly.
                      .file("%{moduleDir}/%{moduleName}.%{outputFormat}"));
          spec.getOutputFormat().convention(OutputFormat.PCF.toString());
          spec.getModuleOutputSeparator()
              .convention(CliEvaluatorOptions.Companion.getDefaults().getModuleOutputSeparator());
          spec.getExpression()
              .convention(CliEvaluatorOptions.Companion.getDefaults().getExpression());

          createModulesTask(project, EvalTask.class, spec)
              .configure(
                  task -> {
                    task.getOutputFile().set(spec.getOutputFile());
                    task.getOutputFormat().set(spec.getOutputFormat());
                    task.getModuleOutputSeparator().set(spec.getModuleOutputSeparator());
                    task.getMultipleFileOutputDir().set(spec.getMultipleFileOutputDir());
                    task.getExpression().set(spec.getExpression());
                  });
        });
  }

  private void configureJavaCodeGenTasks(
      Project project, NamedDomainObjectContainer<JavaCodeGenSpec> specs) {
    specs.all(
        spec -> {
          configureBaseSpec(project, spec);
          configureCodeGenSpec(project, spec);

          spec.getGenerateGetters().convention(false);
          spec.getGenerateJavadoc().convention(false);
          spec.getGeneratePackageInfo().convention(true);
          // Not using `convention()` so that users can disable generation of
          // constructor parameters annotations by setting this property to `null`.
          spec.getParamsAnnotation()
              .set(
                  project.provider(
                      () ->
                          spec.getGenerateSpringBootConfig().get()
                              ? null
                              : "org.pkl.config.java.mapper.Named"));

          createModulesTask(project, JavaCodeGenTask.class, spec)
              .configure(
                  task -> {
                    task.setDescription("Generates Java code from Pkl modules.");
                    task.setGroup(CODEGEN_GROUP);
                    configureCodeGenTask(task, spec);
                    task.getGenerateGetters().set(spec.getGenerateGetters());
                    task.getGenerateJavadoc().set(spec.getGenerateJavadoc());
                    task.getParamsAnnotation().set(spec.getParamsAnnotation());
                    task.getGeneratePackageInfo().set(spec.getGeneratePackageInfo());
                  });
        });

    project.afterEvaluate(
        prj ->
            specs.all(
                spec -> {
                  configureIdeaModule(prj, spec);
                  configureCodeGenSpecSourceDirectories(
                      prj, spec, "java", s -> Optional.of(s.getJava()));
                }));
  }

  private void configureKotlinCodeGenTasks(
      Project project, NamedDomainObjectContainer<KotlinCodeGenSpec> specs) {
    specs.all(
        spec -> {
          configureBaseSpec(project, spec);
          configureCodeGenSpec(project, spec);

          spec.getGenerateKdoc().convention(false);

          createModulesTask(project, KotlinCodeGenTask.class, spec)
              .configure(
                  task -> {
                    task.setDescription("Generates Kotlin code from Pkl modules.");
                    task.setGroup(CODEGEN_GROUP);
                    configureCodeGenTask(task, spec);
                    task.getGenerateKdoc().set(spec.getGenerateKdoc());
                  });
        });

    project.afterEvaluate(
        prj ->
            specs.all(
                spec -> {
                  configureIdeaModule(project, spec);
                  configureCodeGenSpecSourceDirectories(
                      project, spec, "kotlin", this::getKotlinSourceDirectorySet);
                }));
  }

  private void configurePkldocTasks(Project project, NamedDomainObjectContainer<PkldocSpec> specs) {
    specs.all(
        spec -> {
          configureBaseSpec(project, spec);

          spec.getOutputDir()
              .convention(
                  project
                      .getLayout()
                      .getBuildDirectory()
                      .map(it -> it.dir("pkldoc").dir(spec.getName())));

          spec.getNoSymlinks().convention(false);

          createModulesTask(project, PkldocTask.class, spec)
              .configure(
                  task -> {
                    task.setDescription("Generates Pkldoc documentation from Pkl modules.");
                    task.setGroup(DOCUMENTATION_GROUP);
                    task.getOutputDir().set(spec.getOutputDir());
                    task.getNoSymlinks().set(spec.getNoSymlinks());
                  });
        });
  }

  private void configureTestTasks(Project project, NamedDomainObjectContainer<TestSpec> specs) {
    specs.all(
        spec -> {
          configureBaseSpec(project, spec);

          spec.getOverwrite().convention(false);

          var testTask = createModulesTask(project, TestTask.class, spec);
          testTask.configure(
              task -> {
                task.setDescription("Runs Pkl tests.");
                task.setGroup(LifecycleBasePlugin.VERIFICATION_GROUP);
                task.getJunitReportsDir().set(spec.getJunitReportsDir());
                task.getOverwrite().set(spec.getOverwrite());
                task.getTestReporter().set(spec.getTestReporter());
              });

          project
              .getPluginManager()
              .withPlugin(
                  "base",
                  appliedPlugin ->
                      project
                          .getTasks()
                          .named(
                              LifecycleBasePlugin.CHECK_TASK_NAME,
                              checkTask -> checkTask.dependsOn(testTask)));
        });
  }

  private void configureBaseSpec(Project project, BasePklSpec spec) {
    spec.getAllowedModules()
        .convention(
            List.of(
                "repl:", "file:", "modulepath:", "https:", "pkl:", "package:", "projectpackage:"));

    spec.getAllowedResources()
        .convention(
            List.of(
                "env:", "prop:", "file:", "modulepath:", "https:", "package:", "projectpackage:"));

    spec.getEvalRootDir().convention(project.getRootProject().getLayout().getProjectDirectory());

    // Defaulting to OS env vars is bad for reproducibility and cachability.
    // Hence, this spec defaults to empty env vars, which is consistent with other Gradle tasks
    // (e.g., Test) but inconsistent with the Pkl CLI.
    // Therefore, we don't set any initial value for the environmentVariables property.

    // Not using `convention()` to allow the user to unset this property, disabling the cache.
    var systemCacheDir = IoUtils.getSystemModuleCacheDir();
    if (systemCacheDir != null) {
      spec.getModuleCacheDir().set(systemCacheDir.toFile());
    }

    spec.getNoCache().convention(false);

    spec.getTestPort().convention(-1);

    spec.getHttpNoProxy().convention(List.of());

    var gradleProjectDir =
        project.provider(
            () -> project.getLayout().getProjectDirectory().getAsFile().getAbsolutePath());
    spec.getExternalModuleReaders()
        .configureEach(reader -> reader.getWorkingDir().convention(gradleProjectDir));
    spec.getExternalResourceReaders()
        .configureEach(reader -> reader.getWorkingDir().convention(gradleProjectDir));
  }

  private void configureCodeGenSpec(Project project, CodeGenSpec spec) {
    spec.getOutputDir()
        .convention(
            project
                .getLayout()
                .getBuildDirectory()
                .map(it -> it.dir("generated").dir("pkl").dir(spec.getName())));

    spec.getSourceSet()
        .convention(
            project
                .getProviders()
                .provider(
                    () -> {
                      var sourceSets = project.getExtensions().findByType(SourceSetContainer.class);
                      if (sourceSets == null) {
                        return null;
                      }
                      return sourceSets.findByName(SourceSet.MAIN_SOURCE_SET_NAME);
                    }));

    spec.getIndent().convention("  ");

    spec.getGenerateSpringBootConfig().convention(false);

    spec.getSpringBootConfigurationProperties().convention(Collections.emptyMap());

    spec.getImplementSerializable().convention(false);

    spec.getAddGeneratedAnnotation().convention(false);

    configureCodeGenSpecModulePath(project, spec);
  }

  private void configureCodeGenSpecModulePath(Project project, CodeGenSpec spec) {
    // Set module path to all of the configured resources source directories and the compile
    // classpath to find Pkl modules that are classpath resources.
    // Compilation classpath should be correct (vs. runtime classpath) if the library author
    // properly declares upstream libraries as `api` dependencies.
    // We must not use the processResources task as an input here, because it would introduce
    // a circular dependency (because codegen also generates a resources directory).
    //
    // Also note that in this case, we are NOT setting a dependency from the
    // spec.getModulePath() file collection to the sourceSet.getResources().getSourceDirectories()
    // file collection. Doing that would make spec.getModulePath() propagate a dependency
    // on the tasks which contribute to sourceSet.getResources().getSourceDirectories(),
    // and one of them is our own codegen task, which would result in a circular dependency.
    // Refer to configureCodeGenSpecSourceDirectories for logic which links the codegen task
    // to sourceSet.getResources().getSourceDirectories().

    var modulePath = project.files();
    modulePath
        .from(getResourceSourceDirectoriesExceptSpecOutput(spec))
        // This technically breaks the dependency on compile classpath builder tasks,
        // however, compile classpath on a source set is always a plain configuration which
        // has no builder tasks, so this is not an issue.
        .from(spec.getSourceSet().map(SourceSet::getCompileClasspath));
    spec.getModulePath().from(modulePath);
  }

  private Provider<Set<File>> getResourceSourceDirectoriesExceptSpecOutput(CodeGenSpec spec) {
    // Intentionally break the dependency on source set's resources source directory set
    // builder tasks by using `getFiles()` instead of `FileCollection`
    // returned by `getSourceDirectories()`.
    // Additionally, we must exclude our own output, to avoid creating circular dependencies
    // at runtime which invalidate task execution cache.
    return spec.getSourceSet()
        .flatMap(
            sourceSet ->
                spec.getOutputDir()
                    .map(
                        specOutputDir ->
                            sourceSet
                                .getResources()
                                .getSourceDirectories()
                                .filter(
                                    f ->
                                        !f.getAbsolutePath()
                                            .startsWith(
                                                specOutputDir.getAsFile().getAbsolutePath()))
                                .getFiles()));
  }

  private void configureCodeGenSpecSourceDirectories(
      Project project,
      CodeGenSpec spec,
      String languageName,
      Function<? super SourceSet, ? extends Optional<SourceDirectorySet>>
          extractSourceDirectorySet) {
    var task = project.getTasks().named(spec.getName(), CodeGenTask.class);
    var sourceSet = spec.getSourceSet().getOrNull();
    if (sourceSet == null) {
      throw new GradleException(
          "Could not find a source set for code generator '"
              + spec.getName()
              + "'. Either apply a JVM plugin (e.g. 'java') or set the sourceSet property explicitly.");
    }
    extractSourceDirectorySet
        .apply(sourceSet)
        .ifPresentOrElse(
            dirSet -> dirSet.srcDir(task.flatMap(t -> t.getOutputDir().dir(languageName))),
            () ->
                project
                    .getLogger()
                    .debug(
                        "Source directory set for language {} is not available, "
                            + "will not add task {} as its dependency",
                        languageName,
                        task.getName()));
    sourceSet.getResources().srcDir(task.flatMap(t -> t.getOutputDir().dir("resources")));
  }

  private void configureIdeaModule(Project project, CodeGenSpec spec) {
    project
        .getPluginManager()
        .withPlugin(
            "idea",
            plugin -> {
              var module = project.getExtensions().getByType(IdeaModel.class).getModule();
              var outputDir = spec.getOutputDir().get().getAsFile();
              module.getGeneratedSourceDirs().add(outputDir);
              var sourceSet = spec.getSourceSet().getOrNull();
              if (sourceSet == null) {
                throw new GradleException(
                    "Could not find a source set for code generator '"
                        + spec.getName()
                        + "'. Either apply a JVM plugin (e.g. 'java') or set the sourceSet property explicitly.");
              }
              if (sourceSet.getName().toLowerCase(Locale.ROOT).contains("test")) {
                module.getTestSources().from(append(module.getTestSources().getFiles(), outputDir));
              } else {
                module.setSourceDirs(append(module.getSourceDirs(), outputDir));
              }
            });
  }

  private void configureCodeGenTask(CodeGenTask task, CodeGenSpec spec) {
    task.getIndent().set(spec.getIndent());
    task.getOutputDir().set(spec.getOutputDir());
    task.getGenerateSpringBootConfig().set(spec.getGenerateSpringBootConfig());
    task.getSpringBootConfigurationProperties().set(spec.getSpringBootConfigurationProperties());
    task.getImplementSerializable().set(spec.getImplementSerializable());
    task.getAddGeneratedAnnotation().set(spec.getAddGeneratedAnnotation());
    task.getRenames().set(spec.getRenames());
  }

  private <T extends BasePklTask, S extends BasePklSpec> void configureBaseTask(
      ProjectLayout layout, ProviderFactory providers, T task, S spec) {
    task.getWorkingDir().set(layout.getProjectDirectory());
    task.getAllowedModules().set(spec.getAllowedModules());
    task.getAllowedResources().set(spec.getAllowedResources());
    task.getEnvironmentVariables().set(spec.getEnvironmentVariables());
    task.getExternalProperties().set(spec.getExternalProperties());
    task.getModulePath().from(spec.getModulePath());
    task.getSettingsModule().set(spec.getSettingsModule());
    task.getEvalRootDir().set(spec.getEvalRootDir());
    task.getColor().set(spec.getColor());
    task.getNoCache().set(spec.getNoCache());
    task.getModuleCacheDir().set(spec.getModuleCacheDir());
    task.getEvalTimeout().set(spec.getEvalTimeout());
    task.getTestPort().set(spec.getTestPort());
    task.getHttpProxy().set(spec.getHttpProxy());
    task.getHttpNoProxy().set(spec.getHttpNoProxy());
    task.getHttpHeaders().set(spec.getHttpHeaders());
    task.getHttpRewrites().set(spec.getHttpRewrites());
    task.getExternalModuleReaders()
        .set(providers.provider(() -> spec.getExternalModuleReaders().getAsMap()));
    task.getExternalResourceReaders()
        .set(providers.provider(() -> spec.getExternalResourceReaders().getAsMap()));
  }

  private <T extends ModulesTask, S extends ModulesSpec> void configureModulesTask(
      ProjectLayout layout,
      ProviderFactory providers,
      T task,
      S spec,
      @Nullable TaskProvider<AnalyzeImportsTask> analyzeImportsTask,
      @Nullable Transformer<List<?>, List<?>> mapSourceModules) {
    configureBaseTask(layout, providers, task, spec);
    if (mapSourceModules != null) {
      task.getSourceModules().set(spec.getSourceModules().map(mapSourceModules));
    } else {
      task.getSourceModules().set(spec.getSourceModules());
    }
    task.getNoProject().set(spec.getNoProject());
    task.getProjectDir().set(spec.getProjectDir());
    task.getOmitProjectSettings().set(spec.getOmitProjectSettings());
    if (!spec.getTransitiveModules().isEmpty()) {
      task.getTransitiveModules().set(spec.getTransitiveModules());
    } else if (analyzeImportsTask != null) {
      task.dependsOn(analyzeImportsTask);
      // Map the output file provider to the list of transitive files
      // This avoids capturing the task reference directly, making it configuration-cache-safe
      task.getTransitiveModules()
          .set(
              analyzeImportsTask
                  .flatMap(AnalyzeImportsTask::getOutputFile)
                  .map(PluginUtils::parseTransitiveFiles));
    }
  }

  private TaskProvider<AnalyzeImportsTask> createGatherImportsTask(
      Project project, ModulesSpec spec) {
    var layout = project.getLayout();
    var outputFile =
        layout.getBuildDirectory().file("pkl-gradle/imports/" + spec.getName() + ".json");
    var providers = project.getProviders();
    return project
        .getTasks()
        .register(
            spec.getName() + "GatherImports",
            AnalyzeImportsTask.class,
            task -> {
              configureModulesTask(
                  layout,
                  providers,
                  task,
                  spec,
                  null,
                  (modules) ->
                      // only need to analyze imports of file-based modules; it's unlikely that a
                      // non-file-based module will import a file-based module due to security
                      // manager trust levels (see
                      // org.pkl.core.SecurityManagers.getDefaultTrustLevel).
                      modules.stream()
                          .map(PluginUtils::parseModuleNotationToUri)
                          .filter(
                              (it) ->
                                  it.getScheme() == null || it.getScheme().equalsIgnoreCase("file"))
                          .toList());
              task.setDescription(
                  "Compute the set of imports declared by input modules of "
                      + spec.getName()
                      + " Pkl operation");
              task.setGroup("build");
              task.getOutputFormat().set(OutputFormat.JSON.toString());
              task.getOutputFile().set(outputFile);
              task.onlyIf(ignored -> !task.getSourceModules().get().isEmpty());
            });
  }

  /**
   * Implicitly also create a task of type {@link AnalyzeImportsTask}, postfixing the spec name with
   * {@code "GatherImports"}.
   *
   * <p>The resulting task depends on the analyze task, and configures its own input files based on
   * the result of analysis.
   *
   * <p>The end result is that the task automatically has correct up-to-date checks without users
   * needing to manually provide transitive modules.
   */
  private <T extends ModulesTask> TaskProvider<T> createModulesTask(
      Project project, Class<T> taskClass, ModulesSpec spec) {
    var gatherImportsTask = createGatherImportsTask(project, spec);
    var layout = project.getLayout();
    var providers = project.getProviders();
    return project
        .getTasks()
        .register(
            spec.getName(),
            taskClass,
            task -> configureModulesTask(layout, providers, task, spec, gatherImportsTask, null));
  }

  private <T extends BasePklTask> TaskProvider<T> createTask(
      Project project, Class<T> taskClass, BasePklSpec spec) {
    var layout = project.getLayout();
    var providers = project.getProviders();
    return project
        .getTasks()
        .register(
            spec.getName(), taskClass, task -> configureBaseTask(layout, providers, task, spec));
  }

  private <T> Set<T> append(Set<? extends T> set1, T element) {
    Set<T> result = new LinkedHashSet<>(set1.size() + 1);
    result.addAll(set1);
    result.add(element);
    return result;
  }

  private Optional<SourceDirectorySet> getKotlinSourceDirectorySet(SourceSet sourceSet) {
    var kotlinExtension = sourceSet.getExtensions().findByName("kotlin");
    if (kotlinExtension instanceof SourceDirectorySet sourceDirSet) {
      return Optional.of(sourceDirSet);
    }
    return Optional.empty();
  }
}
