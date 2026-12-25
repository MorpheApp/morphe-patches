/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6189
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.oauth2.microg;

import androidx.annotation.Nullable;

/**
 * Access token of the 'Android VR' client, from Morphe MicroG.
 */
public final class YouTubeVRAccountTokenProvider {
    private static final String CLIENT_PACKAGE_NAME = "com.google.android.apps.youtube.vr";
    private static final String CLIENT_CERTIFICATE =
            "MIID0TCCArmgAwIBAgIJAJlUIInu1Y1DMA0GCSqGSIb3DQEBBQUAMH8xCzAJBgNVBAYTAlVTMRMwEQYDVQQIDApDYWxpZm9ybmlhMRYwFAYDVQQHDA1Nb3VudGFpbiBWaWV3MRQwEgYDVQQKDAtHb29nbGUgSW5jLjEQMA4GA1UECwwHQW5kcm9pZDEbMBkGA1UEAwwSeW91dHViZV9hbmRyb2lkX3ZyMB4XDTE1MTEyMjE4NTI0NloXDTQzMDQwOTE4NTI0NlowfzELMAkGA1UEBhMCVVMxEzARBgNVBAgMCkNhbGlmb3JuaWExFjAUBgNVBAcMDU1vdW50YWluIFZpZXcxFDASBgNVBAoMC0dvb2dsZSBJbmMuMRAwDgYDVQQLDAdBbmRyb2lkMRswGQYDVQQDDBJ5b3V0dWJlX2FuZHJvaWRfdnIwggEiMA0GCSqGSIb3DQEBAQUAA4IBDwAwggEKAoIBAQDVcevdE6kbCRJx8Xah0Ez1uesbv7WmHWKH00msXGtOAsXSxhnsyVUrzFgPRBX8V9zYVCJ0ynxZm+WPcyjoHOtYaO+6B9OvQhZDtYlApvFc4imVFZQV67WmEIASp+fpjtJzl807qPL0Hk9abvqhZJhosnnxHzPdiFmUFSxQqcG63ApiQTDIGRgTwkQrGVAjegxJ4FAc2EL9Fx5A4f/21dwQ2rEuIZnVic8SFZEDplu5VYrNcrh+p7yOPZALK942YmJ7qe4AwlsaXVE+n/8fO8KajaRpoLl1ueKwBoAAZegLo6vjWrugt+8UBaYU8GTnUEyXqzLDVNjrXLApFPMH50dlAgMBAAGjUDBOMB0GA1UdDgQWBBRcbphM6+R6MDba+1DyncZw8sYksjAfBgNVHSMEGDAWgBRcbphM6+R6MDba+1DyncZw8sYksjAMBgNVHRMEBTADAQH/MA0GCSqGSIb3DQEBBQUAA4IBAQBl04jow0PQT+u+72cKmlBGMxDPUrziF1SxaJYq9Mvm14ex57/A9t1Z3d9LfAe8EAaXmSTUguIXZObOE64rVM6Dbxs5dTXzYgJ2mCb5QOXlLtfC62G0r6zzA7qpRZ3IwPuabe3bELlN+qyPEd2LFTT9yvIR80KkgJE5ZyuH9WOrvK/A8MDDdBv+ajpmAfHFTQlI4EaFsfd1Brg86MFRmONyX0SDmUcY39+2jnlFwtVwcadNwrKolr3e20GBb0CViG0kfqpWaZ9q6h+csY3KUGblJbj2GEvduWJu4aQzOpjhAizMofrASGuP+pknlTIpRQHFrgbjSQnVMWu8MYuAcriG";

    private static final GoogleAccountTokenProvider.AppToken TOKEN = new GoogleAccountTokenProvider.AppToken(
            CLIENT_PACKAGE_NAME, CLIENT_CERTIFICATE);

    private YouTubeVRAccountTokenProvider() {
    }

    /**
     * Must be called off the main thread.
     *
     * @return The authorization header value, or null if not available.
     */
    @Nullable
    public static String getAuthorization() {
        return TOKEN.getAuthorization();
    }
}
