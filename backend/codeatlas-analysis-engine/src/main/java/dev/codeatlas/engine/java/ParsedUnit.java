package dev.codeatlas.engine.java;

import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.ImportDeclaration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * One parsed Java file plus its import context.
 *
 * @param modulePath    owning module ("" for the root module)
 * @param singleImports simple name → fully qualified name, from {@code import a.b.C;}
 * @param wildcards     packages (or types) imported with {@code import a.b.*;}
 * @param staticSingle  member name → declaring type FQN, from {@code import static a.b.C.m;}
 * @param staticWildcards types imported with {@code import static a.b.C.*;}
 */
record ParsedUnit(
        String path,
        String modulePath,
        boolean test,
        CompilationUnit cu,
        String packageName,
        Map<String, String> singleImports,
        List<String> wildcards,
        Map<String, String> staticSingle,
        List<String> staticWildcards) {

    static ParsedUnit of(String path, String modulePath, boolean test, CompilationUnit cu) {
        String pkg = cu.getPackageDeclaration().map(p -> p.getNameAsString()).orElse("");
        Map<String, String> single = new LinkedHashMap<>();
        List<String> wildcards = new ArrayList<>();
        Map<String, String> staticSingle = new LinkedHashMap<>();
        List<String> staticWildcards = new ArrayList<>();
        for (ImportDeclaration imp : cu.getImports()) {
            String name = imp.getNameAsString();
            if (imp.isStatic()) {
                if (imp.isAsterisk()) {
                    staticWildcards.add(name);
                } else {
                    int dot = name.lastIndexOf('.');
                    if (dot > 0) {
                        staticSingle.putIfAbsent(name.substring(dot + 1), name.substring(0, dot));
                    }
                }
            } else if (imp.isAsterisk()) {
                wildcards.add(name);
            } else {
                single.putIfAbsent(name.substring(name.lastIndexOf('.') + 1), name);
            }
        }
        return new ParsedUnit(path, modulePath, test, cu, pkg, Collections.unmodifiableMap(single),
                List.copyOf(wildcards), Collections.unmodifiableMap(staticSingle), List.copyOf(staticWildcards));
    }
}
