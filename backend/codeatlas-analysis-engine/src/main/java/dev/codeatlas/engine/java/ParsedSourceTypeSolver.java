package dev.codeatlas.engine.java;

import com.github.javaparser.ast.body.TypeDeclaration;
import com.github.javaparser.resolution.TypeSolver;
import com.github.javaparser.resolution.declarations.ResolvedReferenceTypeDeclaration;
import com.github.javaparser.resolution.model.SymbolReference;
import com.github.javaparser.symbolsolver.javaparsermodel.JavaParserFacade;
import java.util.Map;

/**
 * Lets JavaSymbolSolver see repository types through the ASTs we already parsed, instead of a
 * {@code JavaParserTypeSolver} that would re-read and re-parse every source file.
 */
final class ParsedSourceTypeSolver implements TypeSolver {

    private final Map<String, TypeDeclaration<?>> types;
    private TypeSolver parent;

    ParsedSourceTypeSolver(Map<String, TypeDeclaration<?>> types) {
        this.types = types;
    }

    @Override
    public TypeSolver getParent() {
        return parent;
    }

    @Override
    public void setParent(TypeSolver parent) {
        this.parent = parent;
    }

    @Override
    public SymbolReference<ResolvedReferenceTypeDeclaration> tryToSolveType(String name) {
        TypeDeclaration<?> declaration = types.get(name);
        if (declaration == null) {
            return SymbolReference.unsolved();
        }
        return SymbolReference.solved(JavaParserFacade.get(getRoot()).getTypeDeclaration(declaration));
    }

    /** JPMS module-qualified lookups are not modelled; repository types are found by name. */
    @Override
    public SymbolReference<ResolvedReferenceTypeDeclaration> tryToSolveTypeInModule(String qualifiedModuleName,
            String simpleTypeName) {
        return SymbolReference.unsolved();
    }
}
