package com.mbmusic.hubserver.Connections;

import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.apache.hc.core5.http.ParseException;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.view.RedirectView;
import org.springframework.web.util.UriUtils;

import com.mbmusic.hubserver.Common.Utilities.TimeUtils;
import com.mbmusic.hubserver.Connections.Clients.ValkeyClient;
import com.mbmusic.hubserver.Connections.Exceptions.InvalidSessionIdException;
import com.mbmusic.hubserver.Connections.Exceptions.SpotifyAuthorizationException;
import com.mbmusic.hubserver.Connections.Models.SpotifyTokenInfo;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletResponse;
import se.michaelthelin.spotify.exceptions.SpotifyWebApiException;
import se.michaelthelin.spotify.model_objects.credentials.AuthorizationCodeCredentials;

//This controller is responsible for handling any requests related to API connections
@RestController
@RequestMapping("conn")
public class ConnectionController {

    //#region Members
    private SpotifyApiConnection spotifyConnection;

    private ValkeyClient valkeyClient;

    private ConnectionService connectionService;

    //#endregion

    //#region Constructor

    public ConnectionController(SpotifyApiConnection spotifyConnection, ValkeyClient valkeyClient, ConnectionService connectionService) {
        this.spotifyConnection = spotifyConnection;
        this.valkeyClient = valkeyClient;
        this.connectionService = connectionService;
    }

    //#endregion

    //#region Methods

    /**
     * This method performs authorization for the user attempting to log into Spotify
     * @param frontendState The path from which the person tried to log in from in the front end application
     * @return
     */
    @GetMapping("/spotifylogin")
    public RedirectView getSpotifyLogin(
        @RequestParam (name = "frontendState", required = false) String frontendState
    ) {
     
        // Generate a state
        // choose a Character random from this String 
        String AlphaNumericString = "ABCDEFGHIJKLMNOPQRSTUVWXYZ"
        + "0123456789"
        + "abcdefghijklmnopqrstuvxyz"; 

        // Create StringBuffer size of AlphaNumericString 
        StringBuilder stateSb = new StringBuilder(16); 

        for (int i = 0; i < 16; i++) { 

            // generate a random number between 
            // 0 to AlphaNumericString variable length 
            int index 
            = (int)(AlphaNumericString.length() 
            * Math.random()); 

            // add Character one by one in end of sb 
            stateSb.append(AlphaNumericString 
            .charAt(index)); 
        }

        final String finalState = buildStateParameter(frontendState, stateSb.toString());

        SpotifyApiGateway spotifyGateway = spotifyConnection.createEmptySpotifyApiGateway();
        final URI authUri = spotifyGateway.createAuthorizationURI(finalState);

        String responseQuery = authUri.getQuery();

        //Create hash map for organizing the query parms
        HashMap<String, String> parmInfo = new HashMap<String, String>();
        for (String queryParm : responseQuery.split("&")) {
            String[] parmValues = queryParm.split("=");
            parmInfo.put(parmValues[0], parmValues[1]);
        }

        if (parmInfo.get("error") != null) {
            throw new SpotifyAuthorizationException("Access denied. Details: " + parmInfo.get("error"));
        }

        //Validate that the state is the same
        String returnedState = parmInfo.get("state");
        if (returnedState == null || !returnedState.equals(finalState.toString())) {
            throw new SpotifyAuthorizationException("Access denied: State did not match");
        }

        return new RedirectView(authUri.toString());
    }

    /**
     * This method is called by the Spotify API. It is used to generate an authorization and referesh token
     * @note When the state is returned to the client, you must verify that the state in the browser matches the state passed here (double check this)
     * @param code The code returned from the Spotify API used to authenticate the user
     * @param state The state indicating where in the front end application to restore the state
     * @throws IOException IO Exceptions performed while obtaining the authorization code
     * @throws SpotifyWebApiException Exceptions specific to the Spotify API while retrieving the authorization code
     * @throws ParseException Parsing exception when retrieving the Spotify API codes
     * @throws InvalidSessionIdException Invalid session id when upserting the new session id to Valkey
     */
    @GetMapping("/redirect")
    public CompletableFuture<Void> generateSpotifyAuthToken(
        @RequestParam(name="code") String code, 
        @RequestParam(name="state") String state,
        HttpServletResponse response) 
            throws SpotifyWebApiException, IOException, InvalidSessionIdException, URISyntaxException {

        SpotifyApiGateway spotifyGateway = spotifyConnection.createEmptySpotifyApiGateway();
                
        final AuthorizationCodeCredentials authorizationCodeCredentials = 
            spotifyGateway.getAuthorizationCodeCredentials(code);
        
        //Get the current time in UTC
        ZoneId UTC = ZoneId.of("UTC");
        LocalDateTime generatedTimeUTC = LocalDateTime.now(UTC);

        SpotifyTokenInfo newTokenInfo = new SpotifyTokenInfo();
        newTokenInfo.setAccessToken(authorizationCodeCredentials.getAccessToken());
        newTokenInfo.setRefreshToken(authorizationCodeCredentials.getRefreshToken());
        newTokenInfo.setTokenGeneratedAt(generatedTimeUTC);
        newTokenInfo.setExpiresIn(authorizationCodeCredentials.getExpiresIn());

        //Create the session id for the user, and add the session cookie
        UUID newSessionId = UUID.randomUUID();
        Cookie sessionCookie = new Cookie(ConnectionUtils.SPOTIFY_COOKIE_NAME, newSessionId.toString());
        sessionCookie.setSecure(false); //TODO - Set this to TRUE once you have HTTPS set up; Safari does not send/receive cookies with localhost if this is true
        //cookie.setDomain("127.0.0.1");  //NOTE: For testing, you must use 127.0.0.1 instead of "localhost" to match what Spotify requests
        sessionCookie.setHttpOnly(true);
        sessionCookie.setPath("/"); //TODO - Should this be "/api/"?
        sessionCookie.setAttribute("SameSite", "Lax");
        sessionCookie.setMaxAge(TimeUtils.WEEK_SECONDS); //TODO - Configure this with "Remember Me" at one point

        Cookie loggedInCookie = new Cookie(ConnectionUtils.LOGGED_IN_COOKIE_NAME, "true");
        loggedInCookie.setSecure(false);
        loggedInCookie.setHttpOnly(false);
        loggedInCookie.setAttribute("SameSite", "Lax");
        loggedInCookie.setMaxAge(TimeUtils.WEEK_SECONDS);
        loggedInCookie.setPath("/");

        response.addCookie(sessionCookie);
        response.addCookie(loggedInCookie);

        //Declare the URL object used to redirect to the frontend application
        //TODO - Make the domain an environment variable
        
        String redirectString = "http://127.0.0.1:5173" + extractDecodedFrontendPathFromState(state);

        URL redirectUrl = new URI(redirectString).toURL();

        return valkeyClient.upsertSpotifyAPITokenAsync(newSessionId, newTokenInfo)
            .thenAccept(inserted -> {
                if (!inserted){
                    throw new SpotifyAuthorizationException("Failed to insert session information into Valkey");
                }
                
                try {
                    response.sendRedirect(redirectUrl.toString());
                } catch (Exception e) {
                    throw new RuntimeException("Error redirecting to the front end");
                }
            });
    }

    /**
     * This endpoint logs the user out of spotify and clears the necessary cookies
     * @param sessionIdCookie The cookie containing the session id to clear
     * @return
     * @throws InvalidSessionIdException 
     */
    @PostMapping("/spotifylogout")
    public CompletableFuture<Boolean> logOutSpotifyUser(
        @CookieValue(name = ConnectionUtils.SPOTIFY_COOKIE_NAME) Cookie sessionIdCookie,
        @CookieValue(name = ConnectionUtils.LOGGED_IN_COOKIE_NAME) Cookie loggedInCookie,
        HttpServletResponse response
    ) throws InvalidSessionIdException {
            if (sessionIdCookie.getValue() == null || sessionIdCookie.getValue() == "") {
                throw new InvalidSessionIdException("Invalid Session ID");
            }

            UUID sessionId = UUID.fromString(sessionIdCookie.getValue());

            return connectionService.logOutSpotifyUserAsync(sessionId)
                .thenApply(success -> {
                    if (!success) {
                        return false;
                    }

                    Cookie overwriteLoginCookie = new Cookie(ConnectionUtils.LOGGED_IN_COOKIE_NAME, null);
                    overwriteLoginCookie.setSecure(false);
                    overwriteLoginCookie.setHttpOnly(false);
                    overwriteLoginCookie.setAttribute("SameSite", "Lax");
                    overwriteLoginCookie.setMaxAge(TimeUtils.WEEK_SECONDS);
                    overwriteLoginCookie.setPath("/");

                    response.addCookie(overwriteLoginCookie);

                    return true;
                });
    }

    /**
     * This method builds the state parameter to be used throughout the Spotify Authentication/Authorization process
     * @param frontendUrl The URL indicating where in the front end to redirect once authenticated, if present
     * @param stateCode The unique code generated to prevent XSS attacks
     * @return The prepared state parameter, formatted as "encodedurl_stateCode". If the encoded url is null or empty,
     * then it just returns _stateCode
     */
    private static String buildStateParameter(String frontendUrl, String stateCode) {

        if (frontendUrl == null || frontendUrl.isEmpty()) {
            return "_" + stateCode;
        }
        
        return UriUtils.encode(frontendUrl, StandardCharsets.UTF_8) + "_" + stateCode;

    }

    /**
     * This method takes a fully formed state parameter and extracts the front end path from its
     * @param state The completed state parameter containing the frontend path and state formatted as
     * {frontendPath}_{stateCode}
     * @return The decoded frontend path if present. Otherwise returns the root "/" path
     */
    private static String extractDecodedFrontendPathFromState(String state) {
        if (state == null || state.isEmpty()) {
            return "/";
        }

        String[] stateParts = state.split("_");
        if (stateParts.length != 2 || stateParts[0].isEmpty()) {
            return "/";
        }

        return UriUtils.decode(stateParts[0], StandardCharsets.UTF_8);
    }

    /**
     * This method extracts the state code from the fully formed state parameter
     * @param state The completed state parameter containing the frontend path and state formatted as
     * {frontendpath}_{stateCode}
     * @return The state code if present. Otherwise it retruns null.
     */
    private static String extractStateCodeFromState(String state) {
        if (state == null || state.isEmpty()) {
            return null;
        }

        String[] stateParts = state.split("_");
        if (stateParts.length != 2 || stateParts[1].isEmpty()) {
            return null;
        }

        return stateParts[1];
    }

    //#endregion
    
}
