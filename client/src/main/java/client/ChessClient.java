package client;

import model.AuthData;
import model.GameData;
import chess.*;
import remote.ServerMessageObserver;
import remote.websocket.WebSocketFacade;
import websocket.messages.ErrorMessage;
import websocket.messages.LoadGameMessage;
import websocket.messages.NotificationMessage;
import websocket.messages.ServerMessage;

import java.util.*;

import static ui.EscapeSequences.*;

public class ChessClient implements ServerMessageObserver{
    private enum State{
        LOGGED_OUT,
        LOGGED_IN,
        IN_GAME
    }
    private volatile State state = State.LOGGED_OUT;
    private final ServerFacade server;
    private String authToken;
    private List<GameData> games = new ArrayList<>();
    private final String serverUrl;
    private WebSocketFacade ws;
    private Integer currentGameID;
    private volatile ChessGame currentGame;
    private boolean whitePerspective = true;
    private boolean observing = false;
    private final Scanner scanner = new Scanner(System.in);

    public ChessClient(String url) throws ResponseException{
        serverUrl = url;
        server = new ServerFacade(url);
    }

    public void run(){
        System.out.println(SET_TEXT_BOLD + SET_TEXT_COLOR_WHITE + "♕ Welcome to the 240 Chess! Type " + SET_TEXT_COLOR_GREEN +
                "'Help'" + SET_TEXT_COLOR_WHITE + " to get started! ♕" + RESET_TEXT_BOLD_FAINT + RESET_TEXT_COLOR);
        Scanner scanned = new Scanner(System.in);
        var result = "";
        while (!result.equals("quit")){
            System.out.print("\n[" + state + "] >>> ");
            String userInput = scanned.nextLine();
            result = evaluateUserInput(userInput);
            if (result.equals("quit")){
                System.out.print("Exiting program. Come again!\n");
            }
            else {
                System.out.print(result);
            }
        }
    }

    private String evaluateUserInput(String userInput){
        String[] inputs = userInput.split(" ");
        String command = inputs[0].toLowerCase();
        String[] params = Arrays.copyOfRange(inputs, 1, inputs.length);
        try{
            if (state == State.LOGGED_OUT){
                return evaluateLoggedOut(command, params);
            }
            else if (state == State.LOGGED_IN){
                return evaluateLoggedIn(command, params);
            }
            else {
                return evaluateInGame(command, params);
            }
        }
        catch (Exception e){
            return "Something went wrong, please try again.";
        }
    }

    private String evaluateLoggedOut(String command, String[] params) throws ResponseException {
        if (command.equals("help")){
            return help();
        }
        else if (command.equals("register")){
            return register(params);
        }
        else if (command.equals("login")){
            return login(params);
        }
        else if (command.equals("quit")){
            return "quit";
        }
        else{
            return "not valid command\n";
        }
    }

    private String evaluateLoggedIn(String command, String[] params) throws ResponseException{
        if (command.equals("help")){
            return help();
        }
        else if (command.equals("create")){
            return create(params);
        }
        else if (command.equals("list")){
            return list();
        }
        else if (command.equals("join")){
            return join(params);
        }
        else if (command.equals("observe")){
            return observe(params);
        }
        else if (command.equals("logout")){
            return logout();
        }
        else if (command.equals("quit")){
            return "quit";
        }
        else{
            return "not valid command\n";
        }
    }

    private String evaluateInGame(String command, String [] params) throws ResponseException{
        if (command.equals("help")){
            return help();
        }
        else if (command.equals("redraw")){
            return redraw();
        }
        else if (command.equals("leave")){
            return leave();
        }
        else if (command.equals("move")){
            return move(params);
        }
        else if (command.equals("highlight")){
            return highlight(params);
        }
        else if (command.equals("quit")){
            leave();
            return "quit";
        }
        else if (command.equals("resign")){
            return resign();
        }
        else{
            return "not valid command\n";
        }
    }

    private String register(String... params) throws ResponseException{
        if (params.length != 3){
            return "Please enter the following: <USERNAME> <PASSWORD> <EMAIL>\n";
        }
        try{
            AuthData auth = server.register(params[0], params[1], params[2]);
            authToken = auth.authToken();
            state = State.LOGGED_IN;
            return String.format("You're logged in as %s.\n", auth.username());
        }
        catch (ResponseException e){
            if (e.status() == 403){
                return "Username is already taken, try another.\n";
            }
            return "Unable to register user. Please try again.\n";
        }
    }

    private String login(String... params) throws ResponseException{
        if (params.length != 2){
            return "Please enter the following: <USERNAME> <PASSWORD>\n";
        }
        try{
            AuthData auth = server.login(params[0], params[1]);
            authToken = auth.authToken();
            state = State.LOGGED_IN;
            return String.format("You're logged in as %s.\n", auth.username());
        }
        catch (ResponseException e){
            if (e.status() == 401){
                return "Wrong username or password.\n";
            }
            return "Unable to log in user. Please try again.\n";
        }
    }

    private String create(String... params) throws ResponseException{
        if (params.length != 1){
            return "Please enter the following: <NAME>\n";
        }
        try{
            server.createGame(authToken, params[0]);
            return String.format("""
                    Created game '%s'.
                    Use 'list' to see all games available.
                    Use 'join' to join a game.
                    """, params[0]);
        }
        catch (ResponseException e){
            return "Unable to create game. Please try again.\n";
        }
    }

    private String checkPlayerName(String userName){
        if (userName == null){
            return "empty";
        }
        else{
            return userName;
        }
    }

    private String list() throws ResponseException{
        try {
            games = server.listGames(authToken);
            if (games.isEmpty()){
                return "There are no games created. Use 'create' to make a new game\n";
            }
            StringBuilder gamesList = new StringBuilder();
            for (int i = 0; i < games.size(); i++){
                GameData game = games.get(i);
                gamesList.append(String.format("%d. GAME: %s  WHITE: %s  BLACK: %s\n", i+1, game.gameName(),
                        checkPlayerName(game.whiteUsername()), checkPlayerName(game.blackUsername())));
            }
            return gamesList.toString();
        }
        catch (ResponseException e){
            return "Unable to list game(s). Please try again.\n";
        }
    }

    private GameData findGame(String gameNum) throws ResponseException{
        int number;
        try{
            number = Integer.parseInt(gameNum);
            games = server.listGames(authToken);
            if (number < 1 || number > games.size()){
                return null;
            }
            return games.get(number-1);
        }
        catch (NumberFormatException e){
            return null;
        }
    }

    private void startGame(GameData game, boolean white, boolean observer) throws ResponseException{
        whitePerspective = white;
        currentGameID = game.gameID();
        observing = observer;
        state = State.IN_GAME;
        try{
            ws = new WebSocketFacade(serverUrl, this);
            ws.connect(authToken, game.gameID());
        }
        catch (ResponseException e){
            state = State.LOGGED_IN;
            currentGameID = null;
            throw e;
        }
    }

    private String join(String... params) throws ResponseException{
        if (params.length != 2){
            return "Please enter the following: <ID> <WHITE|BLACK>\n";
        }
        String color = params[1].toUpperCase();
        if (!color.equals("WHITE") && !color.equals("BLACK")){
            return "Color must be either 'WHITE' or 'BLACK'.\n";
        }
        GameData game = findGame(params[0]);
        if (game == null){
            return "That game ID doesn't exist. Use 'list' to see games.\n";
        }
        try{
            server.joinGame(authToken, color, game.gameID());
            startGame(game, color.equals("WHITE"), false);
            return "Joined '" + game.gameName() + "' as '" + color + "'.\n";
        }
        catch (ResponseException e){
            if (e.status() == 403){
                return "That color is already taken.\n";
            }
            return "Unable to join game. Please try again.\n";
        }
    }

    private String observe(String... params) throws ResponseException{
        if (params.length != 1){
            return "Please enter the following: <ID>\n.";
        }
        GameData game = findGame(params[0]);
        if (game == null){
            return "That game ID doesn't exist. Use 'list' to see games.\n";
        }

        try{
            startGame(game, true, true);
            return "Observing '" + game.gameName() + "'.\n";
        }
        catch (ResponseException e){
            return "Unable to connect to the game. Please try again.\n";
        }
    }

    private String logout() throws ResponseException{
        try{
            server.logout(authToken);
            authToken = null;
            state = State.LOGGED_OUT;
            return "You have been logged out.\n";
        }
        catch (ResponseException e){
            return "An error has occurred.\n";
        }
    }

    private String redraw(){
        if (currentGame == null){
            return "The board isn't loaded yet.\n";
        }
        return BoardBuilder.printBoard(currentGame.getBoard(), whitePerspective);
    }

    private String leave(){
        try{
            ws.leave(authToken, currentGameID);
        }
        catch (ResponseException e){

        }
        ws.close();
        ws = null;
        currentGameID = null;
        currentGame = null;
        state = State.LOGGED_IN;
        return "You left the game.\n";
    }

    private ChessPosition parseSquare(String text){
        if (text.length() != 2){
            return null;
        }
        char file = Character.toLowerCase(text.charAt(0));
        char rank = text.charAt(1);
        if (file < 'a' || file > 'h' || rank < '1' || rank > '8'){
            return null;
        }
        return new ChessPosition(rank - '0', file - 'a' + 1);
    }

    private ChessPiece.PieceType parsePromotion(String text){
        return switch (text.toLowerCase()){
            case "q", "queen" -> ChessPiece.PieceType.QUEEN;
            case "r", "rook" -> ChessPiece.PieceType.ROOK;
            case "b", "bishop" -> ChessPiece.PieceType.BISHOP;
            case "n", "knight" -> ChessPiece.PieceType.KNIGHT;
            default -> null;
        };
    }

    private boolean isPromotionMove(ChessPosition start, ChessPosition end){
        if (currentGame == null){
            return false;
        }

        ChessPiece piece = currentGame.getBoard().getPiece(start);
        if (piece == null || piece.getPieceType() != ChessPiece.PieceType.PAWN){
            return false;
        }
        return (piece.getTeamColor() == ChessGame.TeamColor.WHITE && end.getRow() == 8) ||
                (piece.getTeamColor() == ChessGame.TeamColor.BLACK && end.getRow() == 1);
    }

    private String move(String... params) throws ResponseException{
        if (observing){
            return "Observers can't make moves.\n";
        }
        if (params.length < 2 || params.length > 3){
            return "Please enter the following: <FROM> <TO>";
        }

        ChessPosition start = parseSquare(params[0]);
        ChessPosition end = parseSquare(params[1]);
        if (start == null || end == null){
            return "Squares must be a letter a-h and a number 1-8\n";
        }

        ChessPiece.PieceType promotion = null;
        if (params.length == 3){
            promotion = parsePromotion(params[2]);
            if (promotion == null){
                return "Promotion must be Q, R, B, or N\n";
            }
        }
        if (promotion == null && isPromotionMove(start, end)){
            return "That pawn is promoting. Add the piece: move " + params[0] + " " + params[1] + " <Q|R|B|N>\n";
        }
        ws.makeMove(authToken, currentGameID, new ChessMove(start, end, promotion));
        return "";
    }

    private String highlight(String... params){
        if (params.length != 1){
            return "Please enter the following: <SQUARE>\n";
        }

        ChessPosition position = parseSquare(params[0]);
        if (position == null){
            return "Squares must be a letter a-h and a number 1-8.\n";
        }

        ChessGame game = currentGame;
        if (game == null){
            return "The board isn't loaded yet.\n";
        }
        if (game.getBoard().getPiece(position) == null){
            return "There is no piece on that square.\n";
        }

        Set<ChessPosition> targets = new HashSet<>();
        for (ChessMove move : game.validMoves(position)){
            targets.add(move.getEndPosition());
        }
        return BoardBuilder.printBoard(game.getBoard(), whitePerspective, position, targets);
    }

    private String resign(){
        if (observing){
            return "Observers can resign. Use the 'leave' command to stop watching";
        }

        System.out.print("Are you sure you want to resign? (yes/no) ");
        String answer = scanner.nextLine().trim().toLowerCase();
        if (!answer.equals("yes") && !answer.equals("y")){
            return "Resign cancelled.\n";
        }
        try{
            ws.resign(authToken, currentGameID);
        }
        catch (ResponseException e){
            return "Unable to reach the game server. Please Try again.\n";
        }
        return "";
    }

    private String help(){
        if (state == State.LOGGED_OUT){
            return """
                    register <USERNAME> <PASSWORD> <EMAIL> - to create an account
                    login <USERNAME> <PASSWORD> - to login to an account
                    quit - exit chess program
                    help - to bring out commands
                    """;
        }
        else if (state == State.LOGGED_IN){
            return """
                    create <NAME> - create a game
                    list - list available games
                    join <ID> <WHITE|BLACK> - join a game
                    observe <ID> - watch a chess match
                    logout - logout of account
                    quit - exit chess program
                    help - to bring out commands
                    """;
        }
        else{
            return """
                    redraw - show the board again
                    move <FROM> <TO> <PROMOTION> (if allowed) - make a chess move
                    highlight <SQUARE> - highlight all possible moves
                    resign - forfeit the game
                    leave - leave the game
                    quit - exit chess program
                    help - to bring out commands
                    """;
        }
    }

    @Override
    public void notify(ServerMessage message){
        switch (message.getServerMessageType()){
            case LOAD_GAME -> {
                currentGame = ((LoadGameMessage) message).getGame();
                System.out.println("\n" + BoardBuilder.printBoard(currentGame.getBoard(), whitePerspective));
            }
            case NOTIFICATION -> System.out.println("\n" + ((NotificationMessage) message).getMessage());
            case ERROR -> System.out.println("\n" + ((ErrorMessage) message).getErrorMessage());
        }
        System.out.print("[" + state + "] >>> ");
    }
}
