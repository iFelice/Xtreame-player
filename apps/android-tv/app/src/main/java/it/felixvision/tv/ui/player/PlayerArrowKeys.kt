package it.felixvision.tv.ui.player

/** Le due frecce verticali del telecomando. */
enum class PlayerArrow { UP, DOWN }

/** Destinazione delle frecce e di OK, dopo i pannelli modali e il volume. */
internal enum class PlayerKeyTarget { PLAYBACK, PAN, CONTROLS }

/** Cosa fa una freccia verticale quando il focus è sulla radice del player. */
enum class PlayerArrowAction {
    /** Live: canale precedente (o successivo) nella lista corrente. */
    LIVE_PREVIOUS_CHANNEL,
    LIVE_NEXT_CHANNEL,

    /** Film ed episodi: apre il pannello del volume senza toccare il livello. */
    VOD_OPEN_VOLUME_PANEL,

    /** Film ed episodi: apre la barra comandi con il focus sulla barra di avanzamento. */
    VOD_OPEN_CONTROLS,
}

/**
 * Regole delle frecce Su/Giù nel player, con il focus sul player.
 *
 * Film ed episodi (compreso il replay di un programma Live):
 * - **Su** apre il pannello del volume, come il volume sui telecomandi che lo
 *   hanno sulle frecce verticali;
 * - **Giù** apre la barra comandi con la timeline.
 *
 * Prima era il contrario (Su apriva la barra, Giù il volume): la richiesta è
 * quella di invertirle, e le due regole stanno qui — pure e senza Compose —
 * per poterle provare senza accendere un player.
 *
 * Il **Live** non cambia: Su/Giù cambiano canale (zapping). Il replay di un
 * programma Live si comporta come un film, perché non c'è zapping.
 *
 * Con il pannello del volume aperto e il focus sul volume le due frecce
 * regolano il livello e non passano da qui: vedi `PlayerVolumeKeys`.
 */
object PlayerArrowKeys {

    internal fun target(zoomed: Boolean, controlsVisible: Boolean, rootFocused: Boolean): PlayerKeyTarget = when {
        !controlsVisible -> PlayerKeyTarget.PLAYBACK
        !rootFocused -> PlayerKeyTarget.CONTROLS
        zoomed -> PlayerKeyTarget.PAN
        else -> PlayerKeyTarget.PLAYBACK
    }

    fun action(arrow: PlayerArrow, liveSource: Boolean, replay: Boolean): PlayerArrowAction {
        val zapping = liveSource && !replay
        return when (arrow) {
            PlayerArrow.UP -> if (zapping) {
                PlayerArrowAction.LIVE_PREVIOUS_CHANNEL
            } else {
                PlayerArrowAction.VOD_OPEN_VOLUME_PANEL
            }
            PlayerArrow.DOWN -> if (zapping) {
                PlayerArrowAction.LIVE_NEXT_CHANNEL
            } else {
                PlayerArrowAction.VOD_OPEN_CONTROLS
            }
        }
    }
}
