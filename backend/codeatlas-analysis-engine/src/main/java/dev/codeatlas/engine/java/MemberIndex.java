package dev.codeatlas.engine.java;

import com.github.javaparser.ast.Node;
import com.github.javaparser.ast.type.Type;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/** Declared members per repository type, used by heuristic call resolution and receiver inference. */
final class MemberIndex {

    /**
     * @param returnType declared return type, null for constructors
     * @param varargs    last parameter is variadic
     */
    record MethodInfo(String typeFqn, String name, int parameterCount, boolean varargs, String key, Type returnType,
            ParsedUnit unit, boolean constructor) {

        boolean accepts(int arguments) {
            return varargs ? arguments >= parameterCount - 1 : arguments == parameterCount;
        }
    }

    record FieldInfo(String typeFqn, String name, String key, Type type, ParsedUnit unit, Node declaration) {
    }

    private final Map<String, List<MethodInfo>> methods = new HashMap<>();
    private final Map<String, Map<String, FieldInfo>> fields = new HashMap<>();
    private final Map<Node, String> declarationKeys = new IdentityHashMap<>();
    private final Map<Node, MethodInfo> methodByDeclaration = new IdentityHashMap<>();

    void addMethod(Node declaration, MethodInfo info) {
        methods.computeIfAbsent(info.typeFqn(), t -> new ArrayList<>()).add(info);
        declarationKeys.put(declaration, info.key());
        methodByDeclaration.put(declaration, info);
    }

    void addField(Node declaration, FieldInfo info) {
        fields.computeIfAbsent(info.typeFqn(), t -> new HashMap<>()).putIfAbsent(info.name(), info);
        declarationKeys.put(declaration, info.key());
    }

    void addDeclaration(Node declaration, String key) {
        declarationKeys.put(declaration, key);
    }

    String keyOf(Node declaration) {
        return declarationKeys.get(declaration);
    }

    MethodInfo method(Node declaration) {
        return methodByDeclaration.get(declaration);
    }

    List<MethodInfo> methods(String typeFqn) {
        return methods.getOrDefault(typeFqn, List.of());
    }

    FieldInfo field(String typeFqn, String name) {
        return fields.getOrDefault(typeFqn, Map.of()).get(name);
    }
}
