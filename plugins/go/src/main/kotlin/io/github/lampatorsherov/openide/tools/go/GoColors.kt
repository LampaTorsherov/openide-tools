package io.github.lampatorsherov.openide.tools.go

import com.intellij.openapi.editor.DefaultLanguageHighlighterColors as D
import com.intellij.openapi.editor.colors.TextAttributesKey
import com.intellij.openapi.editor.markup.TextAttributes
import com.intellij.openapi.options.colors.AttributesDescriptor
import com.intellij.openapi.options.colors.ColorDescriptor
import com.intellij.openapi.options.colors.ColorSettingsPage
import com.intellij.openapi.fileTypes.PlainSyntaxHighlighter
import com.intellij.openapi.fileTypes.SyntaxHighlighter
import com.intellij.ui.JBColor
import java.awt.Color
import java.awt.Font

/** Plugin-local, configurable defaults; never alter shared language defaults. */
internal object GoColors {
    private fun key(name: String, light: Int, dark: Int) = TextAttributesKey.createTextAttributesKey(name,
        TextAttributes(JBColor(Color(light), Color(dark)), null, null, null, Font.PLAIN))
    val NUMBER = key("OPENIDE_GO_NUMBER", 0x1750EB, 0x2AACB8)
    val BUILTIN_TYPE = key("OPENIDE_GO_BUILTIN_TYPE", 0x0033B3, 0xCF8E6D)
    val BUILTIN_FUNCTION = key("OPENIDE_GO_BUILTIN_FUNCTION", 0x0033B3, 0xCF8E6D)
    val PREDECLARED_CONSTANT = key("OPENIDE_GO_PREDECLARED_CONSTANT", 0x0033B3, 0xCF8E6D)
    private fun fallback(name: String, key: TextAttributesKey) = TextAttributesKey.createTextAttributesKey("OPENIDE_GO_$name", key)
    val semantic = mapOf(
        GoSemanticKind.NUMBER to NUMBER, GoSemanticKind.BUILTIN_TYPE to BUILTIN_TYPE,
        GoSemanticKind.BUILTIN_FUNCTION to BUILTIN_FUNCTION, GoSemanticKind.PREDECLARED_CONSTANT to PREDECLARED_CONSTANT,
        GoSemanticKind.PACKAGE to fallback("PACKAGE", D.IDENTIFIER),
        GoSemanticKind.TYPE to fallback("TYPE", D.CLASS_NAME),
        GoSemanticKind.TYPE_PARAMETER to fallback("TYPE_PARAMETER", D.CLASS_NAME),
        GoSemanticKind.PARAMETER to fallback("PARAMETER", D.PARAMETER),
        GoSemanticKind.VARIABLE to fallback("VARIABLE", D.LOCAL_VARIABLE),
        GoSemanticKind.CONSTANT to fallback("CONSTANT", D.CONSTANT),
        GoSemanticKind.FIELD to fallback("FIELD", D.INSTANCE_FIELD),
        GoSemanticKind.FUNCTION to fallback("FUNCTION", D.FUNCTION_CALL),
        GoSemanticKind.FUNCTION_DECLARATION to fallback("FUNCTION_DECLARATION", D.FUNCTION_DECLARATION),
        GoSemanticKind.METHOD to fallback("METHOD", D.FUNCTION_CALL),
        GoSemanticKind.METHOD_DECLARATION to fallback("METHOD_DECLARATION", D.FUNCTION_DECLARATION)
    )
    val MANIFEST_DIRECTIVE = fallback("MANIFEST_DIRECTIVE", D.KEYWORD)
    val MANIFEST_PATH = fallback("MANIFEST_PATH", D.STRING)
    val MANIFEST_VERSION = fallback("MANIFEST_VERSION", D.NUMBER)
    val MANIFEST_CHECKSUM = fallback("MANIFEST_CHECKSUM", D.CONSTANT)
    val MANIFEST_COMMENT = fallback("MANIFEST_COMMENT", D.LINE_COMMENT)
    val MANIFEST_PUNCTUATION = fallback("MANIFEST_PUNCTUATION", D.OPERATION_SIGN)
}

class GoColorSettingsPage : ColorSettingsPage {
    override fun getDisplayName() = "Go"
    override fun getIcon(): javax.swing.Icon? = null
    override fun getHighlighter() = PlainSyntaxHighlighter()
    override fun getDemoText() = """package <PACKAGE>demo</PACKAGE>
import "fmt"
type <TYPE>Box</TYPE>[<TYPE_PARAMETER>T</TYPE> any] struct { <FIELD>Value</FIELD> T }
const <CONSTANT>Limit</CONSTANT> = <NUMBER>123</NUMBER>
func <FUNCTION_DECLARATION>printBox</FUNCTION_DECLARATION>(<PARAMETER>b</PARAMETER> Box[<BUILTIN_TYPE>int</BUILTIN_TYPE>]) {
    <VARIABLE>enabled</VARIABLE> := <PREDECLARED_CONSTANT>true</PREDECLARED_CONSTANT>
    <BUILTIN_FUNCTION>println</BUILTIN_FUNCTION>(enabled)
    <FUNCTION>printBox</FUNCTION>(b)
}
func (b Box[T]) <METHOD_DECLARATION>Get</METHOD_DECLARATION>() T { return b.Value }
b.<METHOD>Get</METHOD>()
"""
    override fun getAdditionalHighlightingTagToDescriptorMap() = GoColors.semantic.mapKeys { it.key.name }
    override fun getAttributeDescriptors() = GoColors.semantic.map { (kind, key) ->
        AttributesDescriptor(when (kind) {
            GoSemanticKind.NUMBER -> "Numeric literal"
            GoSemanticKind.BUILTIN_TYPE -> "Built-in type"
            GoSemanticKind.BUILTIN_FUNCTION -> "Built-in function"
            else -> kind.name.lowercase().replace('_', ' ').replaceFirstChar { it.uppercase() }
        }, key)
    }.toTypedArray()
    override fun getColorDescriptors(): Array<ColorDescriptor> = emptyArray()
}

class GoManifestColorSettingsPage : ColorSettingsPage {
    override fun getDisplayName() = "Go Modules and Workspaces"
    override fun getIcon() = GoIcons.MODULE
    override fun getHighlighter(): SyntaxHighlighter = GoManifestHighlighter()
    override fun getDemoText() = """module example.org/project

go 1.27.0
toolchain go1.27.1
require (
    example.org/dependency v1.2.3 // indirect
)
replace example.org/dependency => ../local
use ./app
example.org/dependency v1.2.3/go.mod h1:AbCdEf0123=
"""
    override fun getAdditionalHighlightingTagToDescriptorMap(): Map<String, TextAttributesKey> = emptyMap()
    override fun getAttributeDescriptors() = arrayOf(
        AttributesDescriptor("Directive", GoColors.MANIFEST_DIRECTIVE), AttributesDescriptor("Module or local path", GoColors.MANIFEST_PATH),
        AttributesDescriptor("Version", GoColors.MANIFEST_VERSION), AttributesDescriptor("Checksum", GoColors.MANIFEST_CHECKSUM),
        AttributesDescriptor("Comment", GoColors.MANIFEST_COMMENT), AttributesDescriptor("Punctuation", GoColors.MANIFEST_PUNCTUATION)
    )
    override fun getColorDescriptors(): Array<ColorDescriptor> = emptyArray()
}
