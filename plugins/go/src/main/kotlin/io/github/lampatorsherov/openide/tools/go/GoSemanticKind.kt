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

/** Translate only known lexical literal scopes from the Go grammar. Do not
 * infer declaration or reference semantics, or mask embedded/error scopes. */
internal fun goLexicalLiteralKind(scopes: List<String>): GoSemanticKind? {
    fun String.isScope(prefix: String) = this == prefix || startsWith("$prefix.")
    if ("source.go" !in scopes || scopes.any { it.isScope("source") && it != "source.go" ||
            it.isScope("string") || it.isScope("comment") || it.isScope("invalid") }) return null
    return when {
        scopes.any { it.isScope("constant.numeric") || it.isScope("constant.number") } -> GoSemanticKind.NUMBER
        scopes.any { it.isScope("constant.language") } -> GoSemanticKind.PREDECLARED_CONSTANT
        else -> null
    }
}
