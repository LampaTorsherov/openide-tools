package io.github.lampatorsherov.openide.tools.go

import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ReadAction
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
    private val warming = java.util.Collections.newSetFromMap(WeakHashMap<Document, Boolean>())
    @Volatile private var closed = false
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
    fun warm(document: Document) {
        if (closed || document.textLength <= 262144) return
        val prefix = prefix(document)
        synchronized(prefixes) { if (!warming.add(document)) return }
        ApplicationManager.getApplication().executeOnPooledThread {
            try {
                val (text, stamp, worker) = ReadAction.computeBlocking<Triple<CharSequence, Long, GoIndentPrefix>, RuntimeException> {
                    Triple(document.immutableCharSequence, document.modificationStamp, prefix.fork())
                }
                // Bound CPU and cache memory, do not hold a read action during scanning.
                worker.warm(text, minOf(text.length, 16 * 1024 * 1024)) { closed }
                if (!closed) ReadAction.computeBlocking<Unit, RuntimeException> {
                    if (document.modificationStamp == stamp) prefix.mergeFrom(worker)
                }
            } finally { synchronized(prefixes) { warming.remove(document) } }
        }
    }
    override fun dispose() { closed = true; synchronized(prefixes) { prefixes.clear(); warming.clear() } }
}
internal fun goDocumentIndent(document: Document): GoIndentPrefix =
    ApplicationManager.getApplication().getService(GoDocumentIndentCache::class.java).prefix(document)

internal fun goWarmDocumentIndent(document: Document) =
    ApplicationManager.getApplication().getService(GoDocumentIndentCache::class.java).warm(document)
