package com.mosaic.gallery;

import android.net.Uri;

/** One photo from the phone's MediaStore. */
final class Photo {
    final long id;
    final long date;   // when it was taken (ms), falling back to when it was added
    final Uri uri;

    Photo(long id, long date, Uri uri) {
        this.id = id;
        this.date = date;
        this.uri = uri;
    }
}
