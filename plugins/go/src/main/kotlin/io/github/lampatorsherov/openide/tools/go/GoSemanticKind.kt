package io.github.lampatorsherov.openide.tools.go

/** Only classifications actually supplied by gopls. Never infer semantics from spelling. */
internal enum class GoSemanticKind {
    NUMBER, BUILTIN_TYPE, BUILTIN_FUNCTION, PREDECLARED_CONSTANT, PACKAGE, TYPE, TYPE_PARAMETER,
    PARAMETER, VARIABLE, CONSTANT, FIELD, FUNCTION, FUNCTION_DECLARATION, METHOD, METHOD_DECLARATION
}
internal fun goSemanticKind(type: String, modifiers: List<String>): GoSemanticKind? {
    val builtin = "defaultLibrary" in modifiers
    val readonly = "readonly" in modifiers
    val declaration = "definition" in modifiers || "declaration" in modifiers
    return when (type) {
        "number" -> GoSemanticKind.NUMBER
        "namespace" -> GoSemanticKind.PACKAGE
        "type", "class", "struct", "interface", "enum" -> if (builtin) GoSemanticKind.BUILTIN_TYPE else GoSemanticKind.TYPE
        "typeParameter" -> GoSemanticKind.TYPE_PARAMETER
        "parameter" -> GoSemanticKind.PARAMETER
        "variable", "enumMember" -> when {
            builtin && (readonly || "bool" in modifiers) -> GoSemanticKind.PREDECLARED_CONSTANT
            readonly || type == "enumMember" -> GoSemanticKind.CONSTANT
            else -> GoSemanticKind.VARIABLE
        }
        "keyword", "macro" -> if (builtin && (readonly || "bool" in modifiers)) GoSemanticKind.PREDECLARED_CONSTANT else null
        "property" -> if (builtin && (readonly || "bool" in modifiers)) GoSemanticKind.PREDECLARED_CONSTANT else GoSemanticKind.FIELD
        "function" -> if (builtin) GoSemanticKind.BUILTIN_FUNCTION else if (declaration) GoSemanticKind.FUNCTION_DECLARATION else GoSemanticKind.FUNCTION
        "method" -> if (declaration) GoSemanticKind.METHOD_DECLARATION else GoSemanticKind.METHOD
        else -> null
    }
}
