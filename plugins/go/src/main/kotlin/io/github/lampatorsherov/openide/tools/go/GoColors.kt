package io.github.lampatorsherov.openide.tools.go

import com.intellij.openapi.editor.colors.TextAttributesKey
import com.intellij.openapi.editor.markup.TextAttributes
import com.intellij.openapi.options.colors.AttributesDescriptor
import com.intellij.openapi.options.colors.ColorDescriptor
import com.intellij.openapi.options.colors.ColorSettingsPage
import com.intellij.openapi.fileTypes.PlainSyntaxHighlighter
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
}

class GoColorSettingsPage : ColorSettingsPage {
    override fun getDisplayName() = "Go"
    override fun getIcon(): javax.swing.Icon? = null
    override fun getHighlighter() = PlainSyntaxHighlighter()
    override fun getDemoText() = "var n <type>int</type> = <num>123</num>\nenabled := <constant>true</constant>\ndisabled := <constant>false</constant>\n<func>println</func>(n)"
    override fun getAdditionalHighlightingTagToDescriptorMap() = mapOf("num" to GoColors.NUMBER, "constant" to GoColors.PREDECLARED_CONSTANT, "type" to GoColors.BUILTIN_TYPE, "func" to GoColors.BUILTIN_FUNCTION)
    override fun getAttributeDescriptors() = arrayOf(AttributesDescriptor("Numeric literal", GoColors.NUMBER), AttributesDescriptor("Predeclared constant", GoColors.PREDECLARED_CONSTANT), AttributesDescriptor("Built-in type", GoColors.BUILTIN_TYPE), AttributesDescriptor("Built-in function", GoColors.BUILTIN_FUNCTION))
    override fun getColorDescriptors(): Array<ColorDescriptor> = emptyArray()
}
