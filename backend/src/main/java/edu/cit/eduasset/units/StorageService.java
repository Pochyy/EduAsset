package edu.cit.eduasset.units;

import org.springframework.web.multipart.MultipartFile;

/**
 * Supabase Storage wrapper. Dev B implements this. Used by Dev A for replacement evidence and
 * by Dev B's intake / incident photo upload.
 * Photos are stored server-side; the signed URL (not the blob) is what other APIs return.
 */
public interface StorageService {

    /**
     * Uploads a file to the configured private Supabase bucket.
     *
     * @param file        the uploaded multipart file
     * @param folder      logical folder prefix, e.g. "incidents" or "replacements"
     * @param filename    suggested filename (may be sanitised inside the implementation)
     * @return the storage object path, suitable for passing to {@link #signedUrl}
     */
    String upload(MultipartFile file, String folder, String filename);

    /**
     * Returns a short-lived signed URL for the given storage path.
     * TTL comes from {@code eduasset.supabase.signed-url-ttl-seconds} (default 300 s).
     */
    String signedUrl(String storagePath);
}
