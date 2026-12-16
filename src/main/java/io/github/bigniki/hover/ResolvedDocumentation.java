package io.github.bigniki.hover;

import com.intellij.codeInsight.javadoc.JavaDocInfoGenerator;
import com.intellij.codeInsight.javadoc.JavaDocUtil;
import com.intellij.lang.java.JavaPsiDocumentationTargetProvider;
import com.intellij.model.Pointer;
import com.intellij.platform.backend.documentation.DocumentationLinkHandler;
import com.intellij.platform.backend.documentation.LinkResolveResult;
import com.intellij.platform.backend.documentation.DocumentationResult;
import com.intellij.platform.backend.documentation.DocumentationTarget;
import com.intellij.platform.backend.documentation.PsiDocumentationTargetProvider;
import com.intellij.platform.backend.presentation.TargetPresentation;
import com.intellij.psi.SmartPointerManager;
import com.intellij.lang.java.JavaDocumentationProvider;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiMethod;
import com.intellij.psi.PsiMethodCallExpression;
import com.intellij.psi.PsiType;
import com.intellij.psi.util.PsiTreeUtil;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

public final class ResolvedDocumentation implements PsiDocumentationTargetProvider, DocumentationLinkHandler {
    @Override
    public @Nullable DocumentationTarget documentationTarget(
        @NotNull PsiElement element,
        @Nullable PsiElement original
    ) {
        if (!(element instanceof PsiMethod method) || original == null) {
            return null;
        }
        if (resolvedType(method, original) == null) {
            return null;
        }
        var target = new CallTarget(method, original);
        return target;
    }

    @Override
    public @Nullable LinkResolveResult resolveLink(@NotNull DocumentationTarget target, @NotNull String url) {
        String prefix = "psi_element://";
        if (!(target instanceof CallTarget site) || !url.startsWith(prefix)) {
            return null;
        }
        var context = site.original();
        var reference = url.substring(prefix.length());
        var element = JavaDocUtil.findReferenceTarget(context.getManager(), reference, context);
        if (element == null) {
            return null;
        }
        var next = new JavaPsiDocumentationTargetProvider().documentationTarget(element, context);
        var result = next == null ? null : LinkResolveResult.resolvedTarget(next);
        return result;
    }

    private record CallTarget(PsiMethod method, PsiElement original) implements DocumentationTarget {
        @Override
        public @NotNull Pointer<CallTarget> createPointer() {
            var declaration = SmartPointerManager.createPointer(method);
            var site = SmartPointerManager.createPointer(original);
            Pointer<CallTarget> pointer = () -> {
                var current = declaration.getElement();
                var token = site.getElement();
                var restored = current == null || token == null ? null : new CallTarget(current, token);
                return restored;
            };
            return pointer;
        }

        @Override
        public @NotNull TargetPresentation computePresentation() {
            var presentation = TargetPresentation.builder(method.getName()).presentation();
            return presentation;
        }

        @Override
        public PsiMethod getNavigatable() {
            return method;
        }

        @Override
        public DocumentationResult computeDocumentation() {
            var html = generateDoc(method, original);
            var result = html == null ? null : DocumentationResult.documentation(html);
            return result;
        }
    }

    static String generateDoc(PsiMethod method, PsiElement original) {
        var html = JavaDocumentationProvider.generateDocStatic(method, original);
        var resolved = resolvedType(method, original);
        var declared = method.getReturnType();
        if (html == null || resolved == null || declared == null) {
            return html;
        }
        var generator = new JavaDocInfoGenerator(method.getProject(), method);
        var before = render(generator, method, declared).replace("/>", ">");
        var after = render(generator, method, resolved);
        var updated = replaceReturnType(html, before, after, method.getName());
        return updated;
    }

    private static PsiType resolvedType(PsiMethod method, PsiElement original) {
        var call = PsiTreeUtil.getParentOfType(original, PsiMethodCallExpression.class, false);
        if (call == null || !method.isEquivalentTo(call.resolveMethod())) {
            return null;
        }
        var declared = method.getReturnType();
        var resolved = call.getType();
        if (declared == null || resolved == null || declared.equals(resolved)) {
            return null;
        }

        return resolved;
    }

    private static String render(JavaDocInfoGenerator generator, PsiMethod method, PsiType type) {
        var result = new StringBuilder();
        generator.generateType(result, type, method, true, false);
        var html = result.toString();
        return html;
    }

    private static String replaceReturnType(String html, String before, String after, String name) {
        int start = html.indexOf("<div class='definition'>");
        int end = html.indexOf("</pre>", start);
        if (start < 0 || end < 0 || before.isEmpty() || after.isEmpty()) {
            return html;
        }

        // A type variable can also occur in the generic declaration and parameter list.
        // IDEA adds optional syntax highlighting inside class links after rendering the type.
        var signature = html.substring(start, end)
            .replaceAll("<code><span [^>]*>([^<]+)</span></code>", "<code>$1</code>");
        int pos = signature.indexOf(before);
        while (pos >= 0) {
            int tail = pos + before.length();
            var suffix = signature.substring(tail).replaceAll("<[^>]+>", "").replace("&nbsp;", "").stripLeading();
            if (suffix.startsWith(name + "(")) {
                var updated = signature.substring(0, pos) + after + signature.substring(tail);
                var result = html.substring(0, start) + updated + html.substring(end);
                return result;
            }
            pos = signature.indexOf(before, tail);
        }
        return html;
    }
}
