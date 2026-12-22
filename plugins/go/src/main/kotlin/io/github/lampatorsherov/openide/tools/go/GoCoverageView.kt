package io.github.lampatorsherov.openide.tools.go

import com.intellij.coverage.CoverageSuitesBundle
import com.intellij.coverage.view.*
import com.intellij.icons.AllIcons
import com.intellij.ide.projectView.PresentationData
import com.intellij.ide.util.treeView.AbstractTreeNode
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.fileEditor.OpenFileDescriptor
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.BaseProjectDirectories.Companion.getBaseDirectories
import com.intellij.psi.*
import com.intellij.psi.impl.FakePsiElement
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.util.ui.ColumnInfo

/** Native selection traverses PsiDirectoryContainer, including in flattened package mode. */
private class GoCoverageGroup(
    private val label: String,
    private val directories: Array<PsiDirectory>,
) : FakePsiElement(), PsiDirectoryContainer {
    override fun getName() = label
    override fun getParent() = directories.first()
    override fun getDirectories() = directories
    override fun getDirectories(scope: GlobalSearchScope) = directories.filter { scope.contains(it.virtualFile) }.toTypedArray()
}

private interface GoCoverageRow {
    val stats: GoCoverageStats
}

private class GoCoverageRoot(project: Project, element: PsiNamedElement, bundle: CoverageSuitesBundle,
                             override val stats: GoCoverageStats) : CoverageListRootNode(project, element, bundle), GoCoverageRow

private class GoCoverageBranch(project: Project, element: PsiNamedElement, bundle: CoverageSuitesBundle,
                               val files: List<GoCoverageFileView>, val module: Boolean) :
    CoverageListNode(project, element, bundle), GoCoverageRow {
    private val level = bundle.goSnapshot()?.filter
    override val stats = files.coverageSum()
    override fun update(presentation: PresentationData) {
        presentation.presentableText = (value as? PsiNamedElement)?.name
        presentation.locationString = level?.band(stats)
        presentation.setIcon(if (module) AllIcons.Nodes.Module else AllIcons.Nodes.Package)
    }
}

private class GoCoverageLeaf(project: Project, file: PsiFile, bundle: CoverageSuitesBundle,
                             val model: GoCoverageFileView) : CoverageListNode(project, file, bundle), GoCoverageRow {
    private val level = bundle.goSnapshot()?.filter
    override val stats get() = model.stats
    override fun update(presentation: PresentationData) {
        super.update(presentation)
        presentation.locationString = level?.band(stats)
    }
}

private class GoCoverageFunctionNode(project: Project, private val snapshot: GoCoverageSnapshot,
                                     private val file: GoCoverageFileView, row: GoCoverageFunctionRow) :
    AbstractTreeNode<GoCoverageFunctionRow>(project, row), GoCoverageRow {
    override val stats = row.stats
    private val function = row.function
    init { myName = function.name }
    override fun getChildren() = emptyList<AbstractTreeNode<*>>()
    override fun update(presentation: PresentationData) {
        presentation.presentableText = function.name
        presentation.locationString = snapshot.filter.band(stats)
        presentation.setIcon(AllIcons.Nodes.Function)
    }
    private fun source() = snapshot.sources[file.path]?.takeIf { it.current(file.path) }?.file
    override fun canNavigate() = source() != null
    override fun canNavigateToSource() = canNavigate()
    override fun navigate(requestFocus: Boolean) {
        val target = source() ?: return
        OpenFileDescriptor(myProject, target, function.identifier).navigate(requestFocus)
    }
}

/** CoverageView supplies sorting, speed search, source synchronization and persistent toolbar settings. */
internal class GoCoverageView(project: Project, bundle: CoverageSuitesBundle, private val snapshot: GoCoverageSnapshot) :
    CoverageViewExtension(project, bundle) {
    private val view get() = snapshot.view
    private val settings get() = CoverageViewManager.getInstance(myProject).stateBean
    private val psi get() = PsiManager.getInstance(myProject)

    override fun createColumnInfos(): Array<ColumnInfo<*, *>> =
        arrayOf(ElementColumnInfo(), PercentageCoverageColumnInfo(1, "Statements", mySuitesBundle))
    override fun getPercentage(columnIdx: Int, node: AbstractTreeNode<*>): String? =
        (node as? GoCoverageRow)?.stats?.display()
    override fun getParentElement(element: PsiElement) = element.parent
    override fun supportFlattenPackages() = true
    override fun hasFullyCoveredNodes() = view.files.values.any { file ->
        file.stats.percent == 100.0 || file.rows.any { it.stats.percent == 100.0 }
    }
    override fun createExtraToolbarActions(): List<AnAction> = listOf(
        GoCoverageJump(mySuitesBundle, false), GoCoverageJump(mySuitesBundle, true),
        GoImportCoverage(), GoExportOriginal(), GoExportCombined(), GoExportHtml(), GoCompareCoverage(), GoDeleteCoverage()
    )

    private fun group(label: String, files: Collection<GoCoverageFileView>): PsiNamedElement {
        val dirs = files.asSequence().mapNotNull { snapshot.sources[it.path]?.file?.parent }.distinct()
            .filter { it.isValid }.mapNotNull { psi.findDirectory(it) }.toList()
        return GoCoverageGroup(label, dirs.ifEmpty {
            listOf(requireNotNull(psi.findDirectory(myProject.getBaseDirectories().first { it.isValid && it.isInLocalFileSystem })))
        }.toTypedArray())
    }

    override fun createRootNode(): AbstractTreeNode<*> = ReadAction.computeBlocking<AbstractTreeNode<*>, RuntimeException> {
        GoCoverageRoot(myProject, group(myProject.name, view.files.values), mySuitesBundle, view.total)
    }

    override fun getChildrenNodes(node: AbstractTreeNode<*>): List<AbstractTreeNode<*>> =
        ReadAction.computeBlocking<List<AbstractTreeNode<*>>, RuntimeException> {
            if (myProject.isDisposed) return@computeBlocking emptyList()
            val hide = settings.isHideFullyCovered
            fun packages(files: Collection<GoCoverageFileView>) = files.groupBy { it.path.parent }.values.map { members ->
                val source = members.first().file.source
                val label = if (source.importPath == "command-line-arguments") source.file.parent.toString() else source.importPath
                GoCoverageBranch(myProject, group(label, members), mySuitesBundle, members, false)
            }
            val children: List<AbstractTreeNode<*>> = when (node) {
                is GoCoverageRoot -> if (settings.isFlattenPackages) packages(view.files.values)
                else view.modules.map { (module, members) ->
                    GoCoverageBranch(myProject, group(module.toString(), members), mySuitesBundle, members, true)
                }
                is GoCoverageBranch -> if (node.module) packages(node.files) else node.files.mapNotNull { model ->
                    val file = snapshot.sources[model.path]?.file ?: return@mapNotNull null
                    if (snapshot.current(file) == null) return@mapNotNull null
                    psi.findFile(file)?.let { GoCoverageLeaf(myProject, it, mySuitesBundle, model) }
                }
                is GoCoverageLeaf -> node.model.rows.map { GoCoverageFunctionNode(myProject, snapshot, node.model, it) }
                else -> emptyList()
            }
            children.filterNot { hide && (it as GoCoverageRow).stats.percent == 100.0 }.onEach { it.setParent(node) }
        }
}
