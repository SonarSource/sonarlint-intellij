/*
 * SonarLint for IntelliJ IDEA
 * Copyright (C) SonarSource Sàrl
 * sonarlint@sonarsource.com
 *
 * This program is free software; you can redistribute it and/or
 * modify it under the terms of the GNU Lesser General Public
 * License as published by the Free Software Foundation; either
 * version 3 of the License, or (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the GNU
 * Lesser General Public License for more details.
 *
 * You should have received a copy of the GNU Lesser General Public
 * License along with this program; if not, write to the Free Software
 * Foundation, Inc., 51 Franklin Street, Fifth Floor, Boston, MA  02
 */
package org.sonarlint.intellij.config.global

import java.util.EnumSet
import javax.swing.table.AbstractTableModel
import org.sonarlint.intellij.config.languages.LanguageStatusCell
import org.sonarlint.intellij.config.languages.PendingLanguageChange
import org.sonarsource.sonarlint.core.rpc.protocol.backend.plugin.ArtifactSourceDto
import org.sonarsource.sonarlint.core.rpc.protocol.backend.plugin.PluginStateDto
import org.sonarsource.sonarlint.core.rpc.protocol.backend.plugin.PluginStatusDto
import org.sonarsource.sonarlint.core.rpc.protocol.common.Language

/**
 * Rows of the enabled languages tab, with one selection state:
 * - [saved] is the selection in the settings when the tab was loaded, limited to the standalone languages. It orders the
 *   rows, so that a row does not move when toggled, and tells which checkboxes are pending changes;
 * - [checked] is what the checkboxes show: the saved selection plus the user's edits. It survives [setStatuses].
 *
 * Only the languages of the two catalogs are listed, minus the unsupported ones and the premium ones that standalone
 * mode supports. The languages of [connectedOnlyLanguages] are listed muted at the bottom.
 *
 * @param standaloneLanguages languages that standalone mode supports.
 * @param connectedOnlyLanguages languages that only connected mode adds. They cannot be selected.
 */
class EnabledLanguagesTableModel(
    private val standaloneLanguages: Set<Language>,
    private val connectedOnlyLanguages: Set<Language>,
    saved: Set<Language>,
) : AbstractTableModel() {

    private var saved: Set<Language> = standaloneOnly(saved)
    private val checked: MutableSet<Language> = EnumSet.noneOf(Language::class.java).apply { addAll(this@EnabledLanguagesTableModel.saved) }

    private var listed: List<Row> = emptyList()
    private var rows: List<Row> = emptyList()

    /** Languages whose retry was just requested. Until they are no longer reported as failed, they are shown as installing and offer no Retry. */
    private val retryRequested: MutableSet<Language> = EnumSet.noneOf(Language::class.java)

    /** A listed language, with the status SLCORE reports for it. */
    private class Row(val language: Language, val status: PluginStatusDto, val connectedOnly: Boolean)

    enum class Column(val header: String) {
        ENABLED("Enabled"),
        ANALYSIS_TYPE("Analysis Type"),
        STATUS("Status"),
    }

    fun setStatuses(statuses: List<PluginStatusDto>) {
        listed = statuses.mapNotNull { toRow(it) }
        // A request is answered once its language is no longer reported as failed, so that a snapshot taken for
        // another reason, where it still reads as failed, does not offer Retry in the middle of the download
        retryRequested.retainAll(listed.filter { it.status.state == PluginStateDto.FAILED }.map { it.language }.toSet())
        sortRows()
    }

    /** The statuses of the listed rows, in the order of the rows. */
    fun listedStatuses(): List<PluginStatusDto> = rows.map { it.status }

    /** Starts again from the settings that were just loaded, keeping the statuses already known. */
    fun reset(saved: Set<Language>) {
        this.saved = standaloneOnly(saved)
        checked.clear()
        checked.addAll(this.saved)
        sortRows()
    }

    override fun getRowCount(): Int = rows.size

    override fun getColumnCount(): Int = Column.entries.size

    override fun getColumnName(column: Int): String = Column.entries[column].header

    override fun getColumnClass(columnIndex: Int): Class<*> = when (Column.entries[columnIndex]) {
        Column.ENABLED -> Boolean::class.javaObjectType
        Column.ANALYSIS_TYPE -> Any::class.java
        Column.STATUS -> LanguageStatusCell::class.java
    }

    /** @return the language of the row at [rowIndex] when its analyzer failed to download and can be downloaded again */
    fun retryableLanguageAt(rowIndex: Int): Language? = rows[rowIndex].takeIf(::canRetry)?.language

    /** Hides Retry for the row at [rowIndex] until its status changes, so that it cannot be asked twice. */
    fun markRetryRequested(rowIndex: Int) {
        if (retryRequested.add(rows[rowIndex].language)) {
            fireTableRowsUpdated(rowIndex, rowIndex)
        }
    }

    /** Offers Retry again for [language], when the request could not be sent. */
    fun unmarkRetryRequested(language: Language) {
        if (retryRequested.remove(language)) {
            val rowIndex = rows.indexOfFirst { it.language == language }
            if (rowIndex >= 0) {
                fireTableRowsUpdated(rowIndex, rowIndex)
            }
        }
    }

    override fun isCellEditable(rowIndex: Int, columnIndex: Int): Boolean {
        return Column.entries[columnIndex] == Column.ENABLED && !rows[rowIndex].connectedOnly
    }

    override fun getValueAt(rowIndex: Int, columnIndex: Int): Any? {
        val row = rows[rowIndex]
        return when (Column.entries[columnIndex]) {
            Column.ENABLED -> row.language in checked
            Column.ANALYSIS_TYPE -> if (row.connectedOnly) LanguageStatusCell.Muted(row.status.pluginName.orEmpty()) else row.status
            Column.STATUS -> statusCell(row)
        }
    }

    override fun setValueAt(aValue: Any?, rowIndex: Int, columnIndex: Int) {
        if (!isCellEditable(rowIndex, columnIndex) || aValue !is Boolean) {
            return
        }
        val language = rows[rowIndex].language
        if (aValue) {
            checked.add(language)
        } else {
            checked.remove(language)
        }
        fireTableRowsUpdated(rowIndex, rowIndex)
    }

    fun selectedLanguages(): Set<Language> = EnumSet.copyOf(checked)

    private fun standaloneOnly(languages: Set<Language>): Set<Language> =
        EnumSet.noneOf(Language::class.java).apply { languages.filterTo(this) { it in standaloneLanguages } }

    private fun toRow(status: PluginStatusDto): Row? {
        val language = status.language ?: return null
        val connectedOnly = language !in standaloneLanguages
        val listable = if (connectedOnly) language in connectedOnlyLanguages else status.state != PluginStateDto.PREMIUM
        return if (listable && status.state != PluginStateDto.UNSUPPORTED) Row(language, status, connectedOnly) else null
    }

    private fun sortRows() {
        rows = listed.sortedWith(
            compareBy<Row> { it.connectedOnly }
                .thenBy { it.language !in saved }
                .thenBy(String.CASE_INSENSITIVE_ORDER) { it.status.pluginName.orEmpty() },
        )
        fireTableDataChanged()
    }

    private fun statusCell(row: Row): LanguageStatusCell {
        if (row.connectedOnly) {
            return LanguageStatusCell.Muted(CONNECTED_ONLY_STATUS)
        }
        val state = if (row.language in saved) row.status.state else PluginStateDto.DISABLED
        if (isRetryRequested(row)) {
            return LanguageStatusCell.Status(PluginStateDto.DOWNLOADING, RETRY_REQUESTED_STATUS, pendingChange(row.language))
        }
        val label = if (state == PluginStateDto.DOWNLOADING) "Installing..." else state.label
        return LanguageStatusCell.Status(state, label, pendingChange(row.language), canRetry(row))
    }

    private fun isRetryRequested(row: Row): Boolean =
        row.language in retryRequested && row.status.state == PluginStateDto.FAILED && row.language in saved

    private fun canRetry(row: Row): Boolean =
        !row.connectedOnly &&
            row.language !in retryRequested &&
            row.status.source == ArtifactSourceDto.ON_DEMAND &&
            row.language in saved &&
            row.status.state == PluginStateDto.FAILED &&
            // A language the user is turning off must not be downloaded again
            pendingChange(row.language) != PendingLanguageChange.WILL_DISABLE

    private fun pendingChange(language: Language): PendingLanguageChange? {
        val isOn = language in checked
        val wasSaved = language in saved
        return when {
            isOn && !wasSaved -> PendingLanguageChange.WILL_ENABLE
            !isOn && wasSaved -> PendingLanguageChange.WILL_DISABLE
            else -> null
        }
    }

    companion object {
        const val RETRY_REQUESTED_STATUS = "Retrying..."
        const val CONNECTED_ONLY_STATUS = "Only with Cloud or Server"
    }
}
