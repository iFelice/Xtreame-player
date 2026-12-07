package it.felixvision.tv.ui.main

import it.felixvision.tv.ui.navigation.DrawerSection

/**
 * Voci del menu laterale effettivamente mostrate.
 *
 * L'**Archivio** c'è solo quando esiste almeno un archivio abilitato: senza, la
 * voce non compare e dal telecomando è come se non esistesse (nessun riquadro
 * vuoto, nessun "in arrivo"). Con almeno un archivio la voce sta nell'ordine di
 * sempre, fra la Guida TV e Cerca.
 */
fun visibleDrawerSections(archiveAvailable: Boolean): List<DrawerSection> =
    if (archiveAvailable) {
        DrawerSection.entries.toList()
    } else {
        DrawerSection.entries.filter { it != DrawerSection.Archivio }
    }

/** Vero se il menu mostra la voce Archivio. */
fun isArchiveSectionVisible(sections: List<DrawerSection>): Boolean =
    sections.contains(DrawerSection.Archivio)
