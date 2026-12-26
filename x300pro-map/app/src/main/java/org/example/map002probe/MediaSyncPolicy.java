package org.example.map002probe;

/** Pure decisions for a caller that has already enumerated the authorized scope. */
final class MediaSyncPolicy {
    static final int REUSE=0, PROCESS=1, RECHECK_PROVIDER=2;
    static final class Fingerprint {
        final long size,modified,generationAdded,generationModified;
        final String mime;
        Fingerprint(long size,long modified,long generationAdded,long generationModified,String mime) {
            this.size=size;this.modified=modified;this.generationAdded=generationAdded;
            this.generationModified=generationModified;this.mime=mime;
        }
        boolean matches(Fingerprint other, boolean hasGeneration) {
            if(other==null || size!=other.size || modified!=other.modified
                    || !(mime==null ? other.mime==null : mime.equals(other.mime)))return false;
            return !hasGeneration || (generationAdded==other.generationAdded
                    && generationModified==other.generationModified);
        }
    }
    static boolean requiresRebuild(String previousVersion,String currentVersion) {
        return previousVersion!=null && !previousVersion.equals(currentVersion);
    }
    static int decide(Fingerprint current,Fingerprint previous,boolean hasGeneration,
            int oldParserVersion,int parserVersion,int status,int source,
            long retryAfter,long now,boolean providerRecoveryProbe) {
        if(current==null || !current.matches(previous,hasGeneration) || oldParserVersion!=parserVersion)
            return PROCESS;
        switch(status) {
            case LocationIndexStore.PENDING: return PROCESS;
            case LocationIndexStore.PERMISSION_REQUIRED: case LocationIndexStore.OPEN_FAILED:
            case LocationIndexStore.PARSE_FAILED: case LocationIndexStore.RETRYABLE:
                return now>=retryAfter ? PROCESS : REUSE;
            case LocationIndexStore.HAS_GPS:
                if(providerRecoveryProbe && source!=LocationIndexStore.VIVO_PROVIDER)return RECHECK_PROVIDER;
                return REUSE;
            case LocationIndexStore.NO_GPS: case LocationIndexStore.INVALID_GPS: case LocationIndexStore.UNSUPPORTED:
                return providerRecoveryProbe && source!=LocationIndexStore.VIVO_PROVIDER ? RECHECK_PROVIDER : REUSE;
            default: return PROCESS;
        }
    }
    private MediaSyncPolicy() { }
}
