package io.github.lampatorsherov.openide.tools.go

import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.Service
import com.intellij.openapi.editor.Document
import com.intellij.openapi.editor.EditorFactory
import com.intellij.openapi.editor.event.DocumentEvent
import com.intellij.openapi.editor.event.DocumentListener
import java.util.WeakHashMap

/** Lazily registered once. Weak document keys and a service-owned subscription
 * avoid retaining closed documents or plugin classes in their user data. */
@Service(Service.Level.APP)
internal class GoDocumentIndentCache : Disposable {
    private val prefixes = WeakHashMap<Document, GoIndentPrefix>()
    init {
        EditorFactory.getInstance().eventMulticaster.addDocumentListener(object : DocumentListener {
            private fun invalidate(event: DocumentEvent) {
                synchronized(prefixes) { prefixes[event.document] }?.invalidate(event.offset)
            }
            override fun beforeDocumentChange(event: DocumentEvent) = invalidate(event)
            override fun documentChanged(event: DocumentEvent) = invalidate(event)
        }, this)
    }
    fun prefix(document: Document): GoIndentPrefix = synchronized(prefixes) { prefixes.getOrPut(document) { GoIndentPrefix() } }
    override fun dispose() { synchronized(prefixes) { prefixes.clear() } }
}
internal fun goDocumentIndent(document: Document): GoIndentPrefix =
    ApplicationManager.getApplication().getService(GoDocumentIndentCache::class.java).prefix(document)
