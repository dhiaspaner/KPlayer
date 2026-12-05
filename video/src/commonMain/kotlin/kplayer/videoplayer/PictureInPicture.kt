package kplayer.videoplayer

import kplayer.core.MediaPlayer
import kplayer.engine.KMediaManager
import kplayer.engine.PictureInPictureController

/** Session-owned presentation state, available even without a Compose surface. */
val MediaPlayer<*, *>.pictureInPicture: PictureInPictureController
    get() = (this as? KMediaManager<*, *>)?.pictureInPicture ?: PictureInPictureController.Unsupported
