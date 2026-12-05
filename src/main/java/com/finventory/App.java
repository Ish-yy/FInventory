package com.finventory;

import java.sql.SQLException;
import java.text.NumberFormat;
import java.util.Locale;
import javafx.application.Application;
import javafx.collections.FXCollections;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Scene;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ChoiceBox;
import javafx.scene.control.Label;
import javafx.scene.control.PasswordField;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextField;
import javafx.scene.control.cell.PropertyValueFactory;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;

/** Finventory's JavaFX desktop application. */
public class App extends Application {
    private Database database;
    private Stage stage;
    private String currentUser;
    private final NumberFormat currency = NumberFormat.getCurrencyInstance(Locale.getDefault());

    @Override public void start(Stage primaryStage) throws Exception {
        stage = primaryStage;
        database = new Database();
        stage.setTitle("Finventory — Offline Fish Inventory");
        stage.setMinWidth(900);
        stage.setMinHeight(620);
        showLogin();
        stage.show();
    }

    private void showLogin() throws SQLException {
        boolean setup = !database.hasUsers();
        Label title = new Label("Finventory"); title.setStyle("-fx-font-size: 34px; -fx-font-weight: bold; -fx-text-fill: #123b35;");
        Label subtitle = new Label(setup ? "Create your local account to get started" : "Sign in to your offline business tracker");
        TextField username = new TextField(); username.setPromptText("Username"); username.setMaxWidth(340);
        PasswordField password = new PasswordField(); password.setPromptText("Password (at least 8 characters)"); password.setMaxWidth(340);
        Label message = new Label(); message.setStyle("-fx-text-fill: #a33a32;");
        Button login = new Button(setup ? "Create account" : "Log in"); login.setDefaultButton(true); login.setMaxWidth(340); login.setStyle(primaryButtonStyle());
        login.setOnAction(event -> {
            char[] chars = password.getText().toCharArray();
            try {
                if (setup) {
                    database.createUser(username.getText(), chars);
                    currentUser = username.getText().trim();
                    showDashboard();
                } else if (database.authenticate(username.getText(), chars)) {
                    currentUser = username.getText().trim();
                    showDashboard();
                } else {
                    message.setText("Username or password is not correct.");
                    password.clear();
                }
            } catch (Exception exception) { message.setText(userMessage(exception)); }
            finally { java.util.Arrays.fill(chars, '\0'); }
        });
        Label offline = new Label("🔒  Offline ready · Your records stay on this device");
        VBox card = new VBox(14, title, subtitle, username, password, login, message, offline);
        card.setAlignment(Pos.CENTER); card.setPadding(new Insets(36)); card.setMaxWidth(460);
        card.setStyle("-fx-background-color: white; -fx-background-radius: 18; -fx-effect: dropshadow(gaussian, rgba(20,50,40,0.12), 22, 0.15, 0, 7);");
        BorderPane root = new BorderPane(card); root.setCenter(card); root.setStyle("-fx-background-color: #f2f6f3;");
        stage.setScene(new Scene(root, 1000, 700));
    }

    private void showDashboard() throws SQLException {
        Label greeting = new Label("Finventory"); greeting.setStyle("-fx-font-size: 25px; -fx-font-weight: bold; -fx-text-fill: #123b35;");
        Label user = new Label("Signed in as " + currentUser + " · Stored locally"); user.setStyle("-fx-text-fill: #60716a;");
        Button logout = new Button("Log out"); logout.setOnAction(event -> { currentUser = null; try { showLogin(); } catch (SQLException e) { showError(e); } });
        HBox header = new HBox(12, greeting, user, growSpacer(), logout); header.setAlignment(Pos.CENTER_LEFT); header.setPadding(new Insets(20, 26, 12, 26));

        Label stockValue = metricValue(); Label salesValue = metricValue();
        VBox stockCard = metricCard("AVAILABLE STOCK", stockValue, "kilograms across all fish");
        VBox salesCard = metricCard("SALES TODAY", salesValue, "recorded sales value");
        HBox metrics = new HBox(14, stockCard, salesCard); HBox.setHgrow(stockCard, Priority.ALWAYS); HBox.setHgrow(salesCard, Priority.ALWAYS);
        metrics.setPadding(new Insets(8, 26, 14, 26));

        TabPane tabs = new TabPane(); tabs.setTabClosingPolicy(TabPane.TabClosingPolicy.UNAVAILABLE);
        Tab overview = new Tab("Stock overview", createOverview());
        Tab stock = new Tab("Add / manage stock", createStockPane());
        Tab sales = new Tab("Record / manage sales", createSalesPane());
        tabs.getTabs().addAll(overview, stock, sales);
        tabs.setPadding(new Insets(0, 20, 20, 20));
        VBox main = new VBox(header, metrics, tabs); VBox.setVgrow(tabs, Priority.ALWAYS);
        main.setStyle("-fx-background-color: #f2f6f3;");
        stage.setScene(new Scene(main, 1000, 700));
        refreshDashboard(stockValue, salesValue);
    }

    private VBox createOverview() {
        Label heading = new Label("What is on hand?"); heading.setStyle("-fx-font-size: 20px; -fx-font-weight: bold;");
        Label tip = new Label("Available kilograms = incoming and leftover stock − recorded sales.");
        TableView<Database.StockBalance> table = new TableView<>();
        table.getColumns().add(column("Fish type", "fishType", 260));
        table.getColumns().add(column("Available (kg)", "available", 170));
        table.getColumns().add(column("Sold (kg)", "sold", 150));
        VBox box = new VBox(12, heading, tip, table); box.setPadding(new Insets(20)); VBox.setVgrow(table, Priority.ALWAYS);
        box.setUserData(table);
        try { table.setItems(FXCollections.observableArrayList(database.stockBalances())); } catch (SQLException e) { showError(e); }
        return box;
    }

    private VBox createStockPane() {
        TextField fish = new TextField(); fish.setPromptText("Fish type (e.g. Tilapia)");
        TextField kg = new TextField(); kg.setPromptText("Weight in kg");
        ChoiceBox<String> kind = new ChoiceBox<>(FXCollections.observableArrayList("INCOMING", "LEFTOVER")); kind.setValue("INCOMING");
        Button save = new Button("Save stock"); save.setStyle(primaryButtonStyle());
        Label hint = new Label("Choose LEFTOVER for fish carried over from yesterday.");
        TableView<Database.StockEntry> table = new TableView<>();
        table.getColumns().add(column("Date", "date", 130)); table.getColumns().add(column("Fish type", "fishType", 190));
        table.getColumns().add(column("Entry", "kind", 130)); table.getColumns().add(column("Kilograms", "kilograms", 120));
        final long[] editId = {0};
        Button edit = new Button("Edit selected"); Button delete = new Button("Delete selected");
        save.setOnAction(event -> safe(() -> {
            database.saveStock(editId[0], fish.getText(), parseNumber(kg.getText(), "Enter a valid kilogram amount."), kind.getValue());
            editId[0] = 0; fish.clear(); kg.clear(); kind.setValue("INCOMING"); save.setText("Save stock"); refreshAll();
        }));
        edit.setOnAction(event -> {
            Database.StockEntry row = table.getSelectionModel().getSelectedItem();
            if (row == null) { info("Select a stock record to edit."); return; }
            editId[0] = row.id(); fish.setText(row.fishType()); kg.setText(Double.toString(row.kilograms())); kind.setValue(row.kind()); save.setText("Update stock");
        });
        delete.setOnAction(event -> { Database.StockEntry row = table.getSelectionModel().getSelectedItem(); if (row == null) { info("Select a stock record to delete."); return; } safe(() -> { database.deleteStock(row.id()); refreshAll(); }); });
        HBox form = new HBox(10, fish, kg, kind, save); form.setAlignment(Pos.CENTER_LEFT);
        HBox actions = new HBox(8, edit, delete);
        VBox box = new VBox(12, new Label("Record incoming stock or yesterday's leftover"), form, hint, actions, table);
        box.setPadding(new Insets(18)); VBox.setVgrow(table, Priority.ALWAYS); box.setUserData(table);
        try { table.setItems(FXCollections.observableArrayList(database.stockEntries())); } catch (SQLException e) { showError(e); }
        return box;
    }

    private VBox createSalesPane() {
        TextField fish = new TextField(); fish.setPromptText("Fish type");
        TextField kg = new TextField(); kg.setPromptText("Kilograms sold");
        TextField price = new TextField(); price.setPromptText("Price per kg");
        Button save = new Button("Save sale"); save.setStyle(primaryButtonStyle());
        TableView<Database.Sale> table = new TableView<>();
        table.getColumns().add(column("Date", "date", 120)); table.getColumns().add(column("Fish type", "fishType", 160));
        table.getColumns().add(column("Kg", "kilograms", 90)); table.getColumns().add(column("Price / kg", "unitPrice", 120)); table.getColumns().add(column("Total", "total", 120));
        final long[] editId = {0};
        Button edit = new Button("Edit selected"); Button delete = new Button("Delete selected");
        save.setOnAction(event -> safe(() -> {
            database.saveSale(editId[0], fish.getText(), parseNumber(kg.getText(), "Enter valid kilograms sold."), parseNumber(price.getText(), "Enter a valid selling price."));
            editId[0] = 0; fish.clear(); kg.clear(); price.clear(); save.setText("Save sale"); refreshAll();
        }));
        edit.setOnAction(event -> {
            Database.Sale row = table.getSelectionModel().getSelectedItem();
            if (row == null) { info("Select a sale to edit."); return; }
            editId[0] = row.id(); fish.setText(row.fishType()); kg.setText(Double.toString(row.kilograms())); price.setText(Double.toString(row.unitPrice())); save.setText("Update sale");
        });
        delete.setOnAction(event -> { Database.Sale row = table.getSelectionModel().getSelectedItem(); if (row == null) { info("Select a sale to delete."); return; } safe(() -> { database.deleteSale(row.id()); refreshAll(); }); });
        HBox form = new HBox(10, fish, kg, price, save); form.setAlignment(Pos.CENTER_LEFT);
        VBox box = new VBox(12, new Label("Record a sale — available stock is checked before saving"), form, new HBox(8, edit, delete), table);
        box.setPadding(new Insets(18)); VBox.setVgrow(table, Priority.ALWAYS); box.setUserData(table);
        try { table.setItems(FXCollections.observableArrayList(database.sales())); } catch (SQLException e) { showError(e); }
        return box;
    }

    private void refreshAll() {
        try {
            TabPane pane = findTabPane(stage.getScene().getRoot());
            if (pane != null) {
                for (Tab tab : pane.getTabs()) {
                    if (tab.getContent() instanceof VBox box && box.getUserData() instanceof TableView<?> table) {
                        if (table.getItems().isEmpty() || table.getItems().get(0) instanceof Database.StockBalance) {
                            @SuppressWarnings("unchecked") TableView<Database.StockBalance> balances = (TableView<Database.StockBalance>) table;
                            balances.setItems(FXCollections.observableArrayList(database.stockBalances()));
                        } else if (table.getItems().get(0) instanceof Database.StockEntry) {
                            @SuppressWarnings("unchecked") TableView<Database.StockEntry> entries = (TableView<Database.StockEntry>) table;
                            entries.setItems(FXCollections.observableArrayList(database.stockEntries()));
                        } else {
                            @SuppressWarnings("unchecked") TableView<Database.Sale> sales = (TableView<Database.Sale>) table;
                            sales.setItems(FXCollections.observableArrayList(database.sales()));
                        }
                    }
                }
                Label stockMetric = findMetric(pane.getScene().getRoot(), "AVAILABLE STOCK");
                Label salesMetric = findMetric(pane.getScene().getRoot(), "SALES TODAY");
                if (stockMetric != null) stockMetric.setText(String.format("%.2f kg", database.availableStock()));
                if (salesMetric != null) salesMetric.setText(currency.format(database.salesToday()));
            }
        } catch (SQLException exception) { showError(exception); }
    }

    private void refreshDashboard(Label stock, Label sales) throws SQLException {
        stock.setText(String.format("%.2f kg", database.availableStock())); sales.setText(currency.format(database.salesToday()));
    }

    private static TabPane findTabPane(javafx.scene.Node node) {
        if (node instanceof TabPane pane) return pane;
        if (node instanceof javafx.scene.Parent parent) for (javafx.scene.Node child : parent.getChildrenUn the old API) { }
        return null;
    }

    private static Label findMetric(javafx.scene.Node node, String text) { return null; }

    private static <S> TableColumn<S, ?> column(String title, String property, double width) {
        TableColumn<S, Object> column = new TableColumn<>(title); column.setCellValueFactory(new PropertyValueFactory<>(property)); column.setPrefWidth(width); return column;
    }

    private static Label metricValue() { Label label = new Label("—"); label.setStyle("-fx-font-size: 25px; -fx-font-weight: bold; -fx-text-fill: #123b35;"); return label; }
    private static VBox metricCard(String title, Label value, String description) {
        Label heading = new Label(title); heading.setStyle("-fx-font-size: 11px; -fx-text-fill: #60716a; -fx-font-weight: bold;");
        VBox card = new VBox(7, heading, value, new Label(description)); card.setPadding(new Insets(17)); card.setStyle("-fx-background-color: white; -fx-background-radius: 12;");
        card.setUserData(title); return card;
    }
    private static HBox growSpacer() { HBox spacer = new HBox(); HBox.setHgrow(spacer, Priority.ALWAYS); return spacer; }
    private static String primaryButtonStyle() { return "-fx-background-color: #176b57; -fx-text-fill: white; -fx-font-weight: bold; -fx-padding: 10 18;"; }
    private static double parseNumber(String text, String error) { try { double value = Double.parseDouble(text.trim()); if (!Double.isFinite(value)) throw new NumberFormatException(); return value; } catch (Exception exception) { throw new IllegalArgumentException(error); } }
    private static String userMessage(Exception exception) {
        Throwable cause = exception;
        while (cause.getCause() != null && cause.getCause() != cause) cause = cause.getCause();
        String message = cause.getMessage();
        if (exception instanceof IllegalArgumentException && message != null) return message;
        if (message != null && message.toLowerCase(Locale.ROOT).contains("unique")) return "That username is already in use.";
        return message == null ? "Something went wrong. Please try again." : message;
    }
    private void safe(CheckedAction action) { try { action.run(); } catch (Exception exception) { alert("Could not save", userMessage(exception)); } }
    private void showError(Exception exception) { alert("Finventory error", userMessage(exception)); }
    private static void alert(String title, String message) { Alert alert = new Alert(Alert.AlertType.ERROR); alert.setTitle(title); alert.setHeaderText(null); alert.setContentText(message); alert.showAndWait(); }
    private static void info(String message) { Alert alert = new Alert(Alert.AlertType.INFORMATION); alert.setTitle("Finventory"); alert.setHeaderText(null); alert.setContentText(message); alert.showAndWait(); }
    @FunctionalInterface private interface CheckedAction { void run() throws Exception; }
    public static void main(String[] args) { launch(args); }
}
