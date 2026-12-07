package it.felixvision.tv.ui.archive

import androidx.compose.ui.graphics.Color
import it.felixvision.tv.data.archive.ArchiveKind
import it.felixvision.tv.ui.theme.FvpColors

/** Icone di tipo dell'archivio: colore e glifo, senza risorse esterne. */
internal object ArchiveTypeIcon {

    fun colorFor(kind: ArchiveKind): Color = when (kind) {
        ArchiveKind.FOLDER -> FvpColors.Orange
        ArchiveKind.VIDEO -> FvpColors.Green
        ArchiveKind.PHOTO -> FvpColors.ContinuaActive
    }

    fun glyph(kind: ArchiveKind): String = when (kind) {
        ArchiveKind.FOLDER -> "DIR"
        ArchiveKind.VIDEO -> "VID"
        ArchiveKind.PHOTO -> "FOT"
    }
}
