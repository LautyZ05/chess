package server.websocket;

import chess.*;
import com.google.gson.Gson;
import dataaccess.*;
import io.javalin.websocket.*;
import model.*;
import websocket.commands.MakeMoveCommand;
import websocket.commands.UserGameCommand;
import org.eclipse.jetty.websocket.api.Session;
import websocket.messages.ErrorMessage;
import websocket.messages.LoadGameMessage;
import websocket.messages.NotificationMessage;


public class WebSocketHandler implements WsConnectHandler, WsMessageHandler, WsCloseHandler{
    private AuthDao authDAO;
    private GameDao gameDAO;
    private final ConnectionManager connections;

    public WebSocketHandler(AuthDao authDAO, GameDao gameDAO, ConnectionManager connections){
        this.authDAO = authDAO;
        this.gameDAO = gameDAO;
        this.connections = connections;
    }

    @Override
    public void handleConnect(WsConnectContext ctx){
        System.out.println("WS is connected");
        ctx.enableAutomaticPings();
    }

    @Override
    public void handleMessage(WsMessageContext ctx){
        var session = ctx.session;
        try{
            UserGameCommand command = new Gson().fromJson(ctx.message(), UserGameCommand.class);
            if (command == null || command.getCommandType() == null || command.getGameID() == null){
                sendError(session, "Error: invalid command");
                return;
            }
            AuthData auth = authDAO.getAuth(command.getAuthToken());
            if (auth == null){
                sendError(session, "Error: unauthorized");
                return;
            }
            GameData game = gameDAO.getGame(command.getGameID());
            if (game == null){
                sendError(session, "Error: game not found");
                return;
            }
            switch (command.getCommandType()){
                case CONNECT -> connect(session, auth, game);
                case MAKE_MOVE -> makeMove(session, auth, game, new Gson().fromJson(ctx.message(), MakeMoveCommand.class));
                case LEAVE -> leave(session, auth, game);
                case RESIGN -> resign(session, auth, game);
            }
        }
        catch (Exception e){
            sendError(session, "Error: something went wrong");
        }
    }

    @Override
    public void handleClose(WsCloseContext ctx){
        connections.remove(ctx.session);
    }

    private void connect(Session session, AuthData auth, GameData game){
        connections.add(game.gameID(), session, auth.username());
        connections.send(session, new LoadGameMessage(game.game()));

        ChessGame.TeamColor color = colorOf(auth.username(), game);
        String text = color == null ? auth.username() + " is observing the game" : auth.username() +
                " joined the game as " + color.toString().toLowerCase();
        connections.broadcastToOthers(game.gameID(), session, new NotificationMessage(text));
    }

    private void makeMove(Session session, AuthData auth, GameData game, MakeMoveCommand command) throws DataAccessException{
        ChessMove move = command.getMove();
        ChessGame chessGame = game.game();
        ChessGame.TeamColor color = colorOf(auth.username(), game);

        if (move == null){
            sendError(session, "Error: invalid move");
            return;
        }
        if (color == null){
            sendError(session, "Error: can't make moves");
            return;
        }
        if (chessGame.isGameOver()){
            sendError(session, "Error: the game is over");
            return;
        }
        if (chessGame.getTeamTurn() != color){
            sendError(session, "Error: it's not your turn");
            return;
        }

        ChessPiece piece = chessGame.getBoard().getPiece(move.getStartPosition());
        if (piece == null || piece.getTeamColor() != color){
            sendError(session, "Error: not your piece");
            return;
        }

        try{
            chessGame.makeMove(move);
        }
        catch (InvalidMoveException e){
            sendError(session, "Error: illegal move");
            return;
        }

        ChessGame.TeamColor opponent = color == ChessGame.TeamColor.WHITE ? ChessGame.TeamColor.BLACK : ChessGame.TeamColor.WHITE;
        String status = null;

        if (chessGame.isInCheckmate(opponent)){
            chessGame.setGameOver(true);
            status = playerName(game, opponent) + " is in checkmate";
        }
        else if (chessGame.isInStalemate(opponent)){
            chessGame.setGameOver(true);
            status = "The game is in stalemate";
        }
        else if (chessGame.isInCheck(opponent)){
            status = playerName(game, opponent) + " is in check";
        }

        saveGame(game , game.whiteUsername(), game.blackUsername(), chessGame);

        connections.broadcastToAll(game.gameID(), new LoadGameMessage(chessGame));
        connections.broadcastToOthers(game.gameID(), session, new NotificationMessage(auth.username() + " moved " + describeMove(move)));

        if (status != null){
            connections.broadcastToAll(game.gameID(), new NotificationMessage(status));
        }
    }

    private void leave(Session session, AuthData auth, GameData game) throws DataAccessException{
        String white = game.whiteUsername();
        String black = game.blackUsername();

        if (auth.username().equals(white)){
            white = null;
        }
        if (auth.username().equals(black)){
            black = null;
        }
        if (white != game.whiteUsername() || black != game.blackUsername()){
            saveGame(game, white, black, game.game());
        }
        connections.remove(session);
        connections.broadcastToAll(game.gameID(), new NotificationMessage(auth.username() + " left the game"));
    }

    private void resign(Session session, AuthData auth, GameData game) throws DataAccessException{
        if (colorOf(auth.username(), game) == null){
            sendError(session, "Error: observer can't resign");
            return;
        }
        ChessGame chessGame = game.game();
        if (chessGame.isGameOver()){
            sendError(session, "Error: the game is already over");
            return;
        }

        chessGame.setGameOver(true);
        saveGame(game, game.whiteUsername(), game.blackUsername(), chessGame);
        connections.broadcastToAll(game.gameID(), new NotificationMessage(auth.username() + " resigned"));
    }

    private void saveGame(GameData game, String white, String black, ChessGame chessGame) throws DataAccessException{
        gameDAO.updateGame(new GameData(game.gameID(), white, black, game.gameName(), chessGame));
    }

    private String playerName(GameData game, ChessGame.TeamColor color){
        String name = color == ChessGame.TeamColor.WHITE ? game.whiteUsername() : game.blackUsername();
        return name != null ?  name : color.toString().toLowerCase();
    }

    private String describeMove(ChessMove move){
        return describePosition(move.getStartPosition()) + " to " + describePosition(move.getEndPosition());
    }

    private String describePosition(ChessPosition position){
        return "" + (char) ('a' + position.getColumn()-1) + position.getRow();
    }

    private ChessGame.TeamColor colorOf(String username, GameData game){
        if (username.equals(game.whiteUsername())){
            return ChessGame.TeamColor.WHITE;
        }
        if (username.equals(game.blackUsername())){
            return ChessGame.TeamColor.BLACK;
        }
        else{
            return null;
        }
    }

    private void sendError(Session session, String message){
        connections.send(session, new ErrorMessage(message));
    }
}
