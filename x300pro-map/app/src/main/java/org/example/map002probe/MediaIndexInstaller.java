package org.example.map002probe;

/** Installs the app's SQLite-backed implementation without coupling the probe to AndroidX. */
public final class MediaIndexInstaller {
    public static void install() {
        MapDataRepository.installIndexFactory((context,photo,video)->
                new MediaIndexSynchronizer(context,photo,video));
    }
    private MediaIndexInstaller() { }
}
