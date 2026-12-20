package com.mosaic.gallery;

import android.net.Uri;

/** One photo from the phone's MediaStore. */
final class Photo {
    final long id;
    final long date;     // best guess at when it was taken (ms)
    final Uri uri;
    final String album;  // folder name, e.g. Camera, WhatsApp Images, Screenshots

    Photo(long id, long date, Uri uri, String album) {
        this.id = id;
        this.date = date;
        this.uri = uri;
        this.album = album;
    }
}
