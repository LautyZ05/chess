package remote.websocket;

import chess.ChessMove;
import client.ResponseException;
import com.google.gson.Gson;
import jakarta.websocket.*;
import remote.ServerMessageObserver;
import websocket.commands.MakeMoveCommand;
import websocket.commands.UserGameCommand;
import websocket.messages.ErrorMessage;
import websocket.messages.LoadGameMessage;
import websocket.messages.NotificationMessage;
import websocket.messages.ServerMessage;

import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;

public class WebSocketFacade extends Endpoint{
    private Session session;

    public WebSocketFacade(String url, ServerMessageObserver observer) throws ResponseException{
        try{
            URI socketURI = new URI(url.replace("http", "ws") + "/ws");
            WebSocketContainer container = ContainerProvider.getWebSocketContainer();
            this.session = container.connectToServer(this, socketURI);
            this.session.addMessageHandler(String.class, message -> observer.notify(parse(message)));
        }
        catch (URISyntaxException | DeploymentException | IOException e){
            throw new ResponseException(500, "Unable to connect to the game server");
        }
    }

    @Override
    public void onOpen(Session session, EndpointConfig endpointConfig){}

    public void connect(String authToken, int gameID) throws ResponseException{
        send(new UserGameCommand(UserGameCommand.CommandType.CONNECT, authToken, gameID));
    }

    public void makeMove(String authToken, int gameID, ChessMove move) throws ResponseException{
        send(new MakeMoveCommand(authToken, gameID, move));
    }

    public void leave(String authToken, int gameID) throws ResponseException{
        send(new UserGameCommand(UserGameCommand.CommandType.LEAVE, authToken, gameID));
    }

    public void resign(String authToken, int gameID) throws ResponseException{
        send(new UserGameCommand(UserGameCommand.CommandType.RESIGN, authToken, gameID));
    }

    private void send(UserGameCommand command) throws ResponseException{
        try{
            session.getBasicRemote().sendText(new Gson().toJson(command));
        }
        catch (IOException e){
            throw new ResponseException(500, "Unable to reach the game server");
        }
    }

    public void close(){
        try{
            if (session != null && session.isOpen()){
                session.close();
            }
        }
        catch (IOException e){

        }
    }

    private ServerMessage parse(String json){
        ServerMessage base = new Gson().fromJson(json, ServerMessage.class);
        return switch (base.getServerMessageType()){
            case LOAD_GAME -> new Gson().fromJson(json, LoadGameMessage.class);
            case ERROR -> new Gson().fromJson(json, ErrorMessage.class);
            case NOTIFICATION -> new Gson().fromJson(json, NotificationMessage.class);
        };
    }
}
