package io.github.bigniki.hover;

import com.intellij.ide.impl.OpenProjectTask;
import com.intellij.lang.java.JavaDocumentationProvider;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.ApplicationStarter;
import com.intellij.openapi.application.ReadAction;
import com.intellij.openapi.application.WriteAction;
import com.intellij.openapi.module.ModuleManager;
import com.intellij.openapi.project.DumbService;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.project.ProjectManager;
import com.intellij.openapi.project.ex.ProjectManagerEx;
import com.intellij.openapi.projectRoots.JavaSdk;
import com.intellij.openapi.projectRoots.ProjectJdkTable;
import com.intellij.openapi.roots.ModuleRootModificationUtil;
import com.intellij.openapi.roots.ProjectRootManager;
import com.intellij.openapi.vfs.LocalFileSystem;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiJavaFile;
import com.intellij.psi.PsiMethodCallExpression;
import com.intellij.psi.PsiManager;
import com.intellij.psi.util.PsiTreeUtil;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.Set;
import java.util.concurrent.TimeUnit;

public final class HoverTest implements ApplicationStarter {

    @Override
    public int getRequiredModality() {
        int modality = NOT_IN_EDT;
        return modality;
    }

    @Override
    public void main(List<String> args) {
        try {
            // Arrange a real local project in the separate headless IDE profile.
            var dir = Files.createTempDirectory(Path.of(System.getProperty("idea.system.path")), "sample");
            var source = Files.writeString(dir.resolve("Sample.java"), """
                import java.util.UUID;
                import java.util.List;
                import static java.util.stream.Collectors.toList;
                class Sample {
                    record AttributeDto(UUID id) {}
                    /** Preserve this documentation. */
                    static <T> T first(List<T> values) { return values.get(0); }
                    void demo(List<AttributeDto> source) {
                        var dto = first(source);
                        int count = source.size();
                        var filtered = source.stream().map(AttributeDto::id).collect(toList());
                    }
                }
                """);
            var app = ApplicationManager.getApplication();
            var home = System.getProperty("hover.test.jdk").replace('\\', '/');
            // Gradle reuses the IDE sandbox across test runs.
            var table = ProjectJdkTable.getInstance();
            var existing = ReadAction.compute(() -> table.findJdk("25"));
            var sdk = existing != null ? existing : JavaSdk.getInstance().createJdk("25", home, false);
            if (existing == null) {
                app.invokeAndWait(() -> WriteAction.runAndWait(() -> table.addJdk(sdk)));
            }
            var project = ProjectManagerEx.getInstanceEx().openProject(dir, OpenProjectTask.build().asNewProject());
            DumbService.getInstance(project).waitForSmartMode();
            var file = LocalFileSystem.getInstance().refreshAndFindFileByNioFile(source);
            app.invokeAndWait(() -> WriteAction.runAndWait(() -> {
                ProjectRootManager.getInstance(project).setProjectSdk(sdk);
                var module = ModuleManager.getInstance(project).newModule(dir.resolve("sample.iml"), "JAVA_MODULE");
                ModuleRootModificationUtil.updateModel(module, model -> {
                    model.addContentEntry(file.getParent()).addSourceFolder(file.getParent(), false);
                    model.setSdk(sdk);
                });
            }));
            DumbService.getInstance(project).waitForSmartMode();

            // Run after indexing so the Java resolver can infer generic arguments.
            var exercised = new CompletableFuture<Void>();
            DumbService.getInstance(project).smartInvokeLater(() -> {
                try {
                    exercise(project, file);
                    exercised.complete(null);
                } catch (Throwable failure) {
                    exercised.completeExceptionally(failure);
                }
            });
            exercised.get(90, TimeUnit.SECONDS);

            app.invokeAndWait(() -> ProjectManager.getInstance().closeAndDispose(project));
            System.out.println("HOVER TEST PASSED");
            app.invokeLater(app::exit);
        } catch (Throwable failure) {
            failure.printStackTrace();
            System.exit(2);
        }
    }

    private static void exercise(Project project, VirtualFile source) {
        // Arrange the expected results for class and method type parameters.
        var file = (PsiJavaFile) PsiManager.getInstance(project).findFile(source);
        var verified = new HashSet<String>();
        for (var call : PsiTreeUtil.findChildrenOfType(file, PsiMethodCallExpression.class)) {
            var token = call.getMethodExpression().getReferenceNameElement();
            var name = token.getText();
            var expected = switch (name) {
                case "stream" -> "Stream<AttributeDto>";
                case "map" -> "Stream<UUID>";
                case "collect" -> "List<UUID>";
                case "first" -> "AttributeDto";
                case "size" -> "int";
                default -> null;
            };
            if (expected == null) {
                continue;
            }

            // Act through the registered Java documentation providers.
            var method = call.resolveMethod();
            var provider = new ResolvedDocumentation();
            var target = provider.documentationTarget(method, token);
            var html = ResolvedDocumentation.generateDoc(method, token);
            if ("size".equals(name) && target == null) {
                html = JavaDocumentationProvider.generateDocStatic(method, token);
            } else if (target == null || target.createPointer().dereference().computeDocumentation() == null) {
                throw new AssertionError(name);
            }

            // Assert the signature and the original documentation survive rendering.
            var text = html.replaceAll("<[^>]+>", "").replace("&lt;", "<").replace("&gt;", ">")
                .replace("&nbsp;", " ").replace("java.util.stream.", "").replace("java.util.", "")
                .replace("Sample.", "").replaceAll("\\s+", "");
            if (!text.contains(expected + name + "(")) {
                throw new AssertionError(name + " expected " + expected + " in " + html);
            }
            if ("first".equals(name) && !html.contains("Preserve this documentation.")) {
                throw new AssertionError(html);
            }
            String link = "psi_element://java.util.UUID";
            if ("map".equals(name) && (!html.contains(link) || provider.resolveLink(target, link) == null)) {
                throw new AssertionError("Missing hyperlink: " + html);
            }
            verified.add(name);
        }
        if (!verified.equals(Set.of("stream", "map", "collect", "first", "size"))) {
            throw new AssertionError(verified);
        }
        System.out.println("Verified: " + verified);
    }
}
