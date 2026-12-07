package it.felixvision.tv.ui.main

import it.felixvision.tv.ui.navigation.DrawerSection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Voce "Archivio" del menu laterale: fra la Guida TV e Cerca, presente solo con
 * almeno un archivio abilitato.
 */
class VisibleSectionsTest {

    @Test
    fun `senza archivi la voce non c'è`() {
        val sections = visibleDrawerSections(archiveAvailable = false)

        assertFalse(isArchiveSectionVisible(sections))
        assertEquals(DrawerSection.entries.filterNot { it == DrawerSection.Archivio }, sections)
    }

    @Test
    fun `con almeno un archivio la voce c'è e sta fra Guida TV e Cerca`() {
        val sections = visibleDrawerSections(archiveAvailable = true)

        assertTrue(isArchiveSectionVisible(sections))
        val guida = sections.indexOf(DrawerSection.GuidaTv)
        val archivio = sections.indexOf(DrawerSection.Archivio)
        val cerca = sections.indexOf(DrawerSection.Cerca)

        assertEquals(guida + 1, archivio)
        assertEquals(archivio + 1, cerca)
    }

    @Test
    fun `l'ordine delle altre voci non cambia`() {
        val sections = visibleDrawerSections(archiveAvailable = true)

        assertEquals(DrawerSection.Novita, sections.first())
        assertEquals(DrawerSection.Impostazioni, sections.last())
        assertEquals("Archivio", DrawerSection.Archivio.label)
    }
}
