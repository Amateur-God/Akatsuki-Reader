import mihon.buildlogic.GoogleDriveOAuth

private const val CLIENT_REDIRECT = "com.googleusercontent.apps.123:/oauth2redirect"

fun main() {
    // The redirect the app asks Google for is the one the shipped client registered: Google
    // compares it exactly and answers anything else with redirect_uri_mismatch (issue #73).
    val clientJson = """
        {
          "installed": {
            "client_id": "123.apps.googleusercontent.com",
            "project_id": "hyoukan",
            "auth_uri": "https://accounts.google.com/o/oauth2/auth",
            "token_uri": "https://accounts.google.com/o/oauth2/token",
            "client_secret": "secret",
            "redirect_uris": ["$CLIENT_REDIRECT"]
          }
        }
    """.trimIndent()

    val registered = GoogleDriveOAuth.registeredRedirects(clientJson)
    check(registered == listOf(CLIENT_REDIRECT)) {
        "FAIL: the redirect the client registered must be read out of the file: $registered"
    }
    check(GoogleDriveOAuth.resolveRedirect(null, clientJson) == CLIENT_REDIRECT) {
        "FAIL: a build must ask for the redirect its client registered"
    }
    check(GoogleDriveOAuth.schemeOf(CLIENT_REDIRECT) == "com.googleusercontent.apps.123") {
        "FAIL: the manifest has to answer on the scheme the build asks for"
    }

    // A web client lists the same array; the first entry that the app can receive wins.
    val webClient = """{"web":{"client_id":"x","redirect_uris":["http://localhost","app.houri:/oauth2redirect"]}}"""
    val webRegistered = GoogleDriveOAuth.registeredRedirects(webClient)
    check(webRegistered == listOf("http://localhost", "app.houri:/oauth2redirect")) {
        "FAIL: every listed redirect must be read: $webRegistered"
    }
    check(GoogleDriveOAuth.resolveRedirect(null, webClient) == "app.houri:/oauth2redirect") {
        "FAIL: a redirect the app cannot receive must be skipped"
    }

    // An Android client has no redirect of its own in the file; Google derives it from the client
    // id, the way its own documentation for native apps does.
    val androidClient = """{"installed":{"client_id":"123456789012-abc.apps.googleusercontent.com"}}"""
    check(GoogleDriveOAuth.registeredRedirects(androidClient).isEmpty()) {
        "FAIL: a client file without a redirect list has no redirect"
    }
    check(GoogleDriveOAuth.clientId(androidClient) == "123456789012-abc.apps.googleusercontent.com") {
        "FAIL: the client id must be read out of the file"
    }
    check(
        GoogleDriveOAuth.resolveRedirect(null, androidClient) ==
            "com.googleusercontent.apps.123456789012-abc:/oauth2redirect",
    ) {
        "FAIL: a client without a redirect list must fall back to the scheme Google derives"
    }

    // An explicit property wins over the file - the escape hatch for a client whose JSON does not
    // list its redirect.
    check(GoogleDriveOAuth.resolveRedirect("app.houri:/oauth2redirect", clientJson) == "app.houri:/oauth2redirect") {
        "FAIL: the explicit redirect must win"
    }
    check(GoogleDriveOAuth.resolveRedirect("  ", clientJson) == CLIENT_REDIRECT) {
        "FAIL: a blank property must not win over the file"
    }

    // Without a client file the build keeps the inherited redirect, so an existing local setup
    // still works.
    check(GoogleDriveOAuth.resolveRedirect(null, null) == GoogleDriveOAuth.LEGACY_REDIRECT) {
        "FAIL: a build without a client file must keep the inherited redirect"
    }
    check(GoogleDriveOAuth.resolveRedirect(null, "") == GoogleDriveOAuth.LEGACY_REDIRECT) {
        "FAIL: an empty client file must keep the inherited redirect"
    }
    check(GoogleDriveOAuth.registeredRedirects(null).isEmpty()) {
        "FAIL: a missing client file lists no redirect"
    }
    check(GoogleDriveOAuth.clientId(null) == null) {
        "FAIL: a missing client file has no client id"
    }
    check(GoogleDriveOAuth.clientIdRedirect(null) == null) {
        "FAIL: a missing client file has no derived redirect"
    }
    check(GoogleDriveOAuth.schemeOf(GoogleDriveOAuth.LEGACY_REDIRECT) == "eu.kanade.google.oauth") {
        "FAIL: the inherited redirect keeps its scheme"
    }

    // The app can only receive a custom scheme with a host or a path.
    check(GoogleDriveOAuth.isReceivable("app.houri:/oauth2redirect")) { "FAIL: a custom scheme is receivable" }
    check(GoogleDriveOAuth.isReceivable("app.houri://oauth")) { "FAIL: a custom scheme with a host is receivable" }
    check(!GoogleDriveOAuth.isReceivable("http://localhost")) { "FAIL: a web redirect is not receivable" }
    check(!GoogleDriveOAuth.isReceivable("https://app.houri/oauth2redirect")) {
        "FAIL: a web redirect is not receivable"
    }
    check(!GoogleDriveOAuth.isReceivable("urn:ietf:wg:oauth:2.0:oob")) { "FAIL: a urn is not receivable" }
    check(!GoogleDriveOAuth.isReceivable("")) { "FAIL: an empty redirect is not receivable" }
    check(!GoogleDriveOAuth.isReceivable("oauth2redirect")) { "FAIL: a redirect without a scheme is not receivable" }

    println("ok: Google Drive OAuth redirect resolution")
}
