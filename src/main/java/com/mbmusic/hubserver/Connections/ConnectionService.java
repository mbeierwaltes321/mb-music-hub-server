package com.mbmusic.hubserver.Connections;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import org.springframework.stereotype.Service;

import com.mbmusic.hubserver.Common.DataAccess;
import com.mbmusic.hubserver.Connections.Clients.ValkeyClient;
import com.mbmusic.hubserver.Connections.Exceptions.InvalidSessionIdException;

@Service
public class ConnectionService {
    //#region Members

    private DataAccess da;
    
    private ValkeyClient valkeyClient;

    //#endregion

    //#region Constructor

    public ConnectionService(DataAccess da, ValkeyClient valkeyClient) {
        this.da = da;
        this.valkeyClient = valkeyClient;
    }

    //#endregion

    //#region Methods
    public CompletableFuture<Boolean> logOutSpotifyUserAsync(UUID sessionId) 
        throws InvalidSessionIdException {
        return valkeyClient.removeTokenAsync(sessionId);
    }

    //#endregion
}
