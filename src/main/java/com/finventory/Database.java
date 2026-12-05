package com.finventory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/** SQLite persistence layer. The database is stored in the user's home directory. */
final class Database {
    private final String url;

    Database() throws IOException, SQLException {
        Path directory = Path.of(System.getProperty("user.home"), ".finventory");
        Files.createDirectories(directory);
        Path databaseFile = directory.resolve("finventory.db");
        url = "jdbc:sqlite:" + databaseFile.toAbsolutePath();
        initialize();
    }

    private Connection connect() throws SQLException {
        Connection connection = DriverManager.getConnection(url);
        try (Statement statement = connection.createStatement()) {
            statement.execute("PRAGMA foreign_keys = ON");
            statement.execute("PRAGMA busy_timeout = 5000");
        }
        return connection;
    }

    private void initialize() throws SQLException {
        try (Connection connection = connect(); Statement statement = connection.createStatement()) {
            statement.execute("CREATE TABLE IF NOT EXISTS users (id INTEGER PRIMARY KEY, username TEXT NOT NULL UNIQUE COLLATE NOCASE, password_salt TEXT NOT NULL, password_hash TEXT NOT NULL, created_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP)");
            statement.execute("CREATE TABLE IF NOT EXISTS fish (id INTEGER PRIMARY KEY, name TEXT NOT NULL UNIQUE COLLATE NOCASE)");
            statement.execute("CREATE TABLE IF NOT EXISTS stock_entries (id INTEGER PRIMARY KEY, fish_id INTEGER NOT NULL REFERENCES fish(id), entry_date TEXT NOT NULL DEFAULT (date('now','localtime')), kind TEXT NOT NULL CHECK(kind IN ('INCOMING','LEFTOVER')), kilograms REAL NOT NULL CHECK(kilograms > 0))");
            statement.execute("CREATE TABLE IF NOT EXISTS sales (id INTEGER PRIMARY KEY, fish_id INTEGER NOT NULL REFERENCES fish(id), sale_date TEXT NOT NULL DEFAULT (date('now','localtime')), kilograms REAL NOT NULL CHECK(kilograms > 0), unit_price REAL NOT NULL CHECK(unit_price >= 0))");
            statement.execute("CREATE INDEX IF NOT EXISTS idx_stock_date ON stock_entries(entry_date)");
            statement.execute("CREATE INDEX IF NOT EXISTS idx_sales_date ON sales(sale_date)");
        }
    }

    boolean hasUsers() throws SQLException {
        try (Connection c = connect(); Statement s = c.createStatement(); ResultSet rs = s.executeQuery("SELECT EXISTS(SELECT 1 FROM users)")) {
            return rs.next() && rs.getInt(1) == 1;
        }
    }

    void createUser(String username, char[] password) throws SQLException {
        String cleanName = username == null ? "" : username.trim();
        if (cleanName.length() < 3) throw new IllegalArgumentException("Username must be at least 3 characters.");
        if (password == null || password.length < 8) throw new IllegalArgumentException("Password must be at least 8 characters.");
        PasswordService.Credentials credentials = PasswordService.hash(password);
        try (Connection c = connect(); PreparedStatement p = c.prepareStatement("INSERT INTO users(username,password_salt,password_hash) VALUES(?,?,?)")) {
            p.setString(1, cleanName);
            p.setString(2, credentials.salt());
            p.setString(3, credentials.hash());
            p.executeUpdate();
        }
    }

    boolean authenticate(String username, char[] password) throws SQLException {
        try (Connection c = connect(); PreparedStatement p = c.prepareStatement("SELECT password_salt,password_hash FROM users WHERE username=?")) {
            p.setString(1, username == null ? "" : username.trim());
            try (ResultSet rs = p.executeQuery()) {
                return rs.next() && PasswordService.verify(password, rs.getString(1), rs.getString(2));
            }
        }
    }

    List<StockEntry> stockEntries() throws SQLException {
        List<StockEntry> result = new ArrayList<>();
        String sql = "SELECT s.id,s.entry_date,f.name,s.kind,s.kilograms FROM stock_entries s JOIN fish f ON f.id=s.fish_id ORDER BY s.entry_date DESC,s.id DESC";
        try (Connection c = connect(); Statement s = c.createStatement(); ResultSet rs = s.executeQuery(sql)) {
            while (rs.next()) result.add(new StockEntry(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getDouble(5)));
        }
        return result;
    }

    List<Sale> sales() throws SQLException {
        List<Sale> result = new ArrayList<>();
        String sql = "SELECT s.id,s.sale_date,f.name,s.kilograms,s.unit_price FROM sales s JOIN fish f ON f.id=s.fish_id ORDER BY s.sale_date DESC,s.id DESC";
        try (Connection c = connect(); Statement s = c.createStatement(); ResultSet rs = s.executeQuery(sql)) {
            while (rs.next()) {
                double kg = rs.getDouble(4), price = rs.getDouble(5);
                result.add(new Sale(rs.getLong(1), rs.getString(2), rs.getString(3), kg, price, kg * price));
            }
        }
        return result;
    }

    void saveStock(long id, String fishName, double kilograms, String kind) throws SQLException {
        String name = cleanFishName(fishName);
        requirePositive(kilograms, "Kilograms must be greater than zero.");
        if (!kind.equals("INCOMING") && !kind.equals("LEFTOVER")) throw new IllegalArgumentException("Choose incoming stock or leftover stock.");
        try (Connection c = connect()) {
            c.setAutoCommit(false);
            try {
                long fishId = ensureFish(c, name);
                if (id == 0) {
                    try (PreparedStatement p = c.prepareStatement("INSERT INTO stock_entries(fish_id,kind,kilograms) VALUES(?,?,?)")) {
                        p.setLong(1, fishId); p.setString(2, kind); p.setDouble(3, kilograms); p.executeUpdate();
                    }
                } else {
                    if (availableWithoutSale(c, fishId, 0) + stockQuantity(c, fishId, id) - kilograms < -0.000001) {
                        throw new IllegalArgumentException("This change would make the stock balance negative.");
                    }
                    try (PreparedStatement p = c.prepareStatement("UPDATE stock_entries SET fish_id=?,kind=?,kilograms=? WHERE id=?")) {
                        p.setLong(1, fishId); p.setString(2, kind); p.setDouble(3, kilograms); p.setLong(4, id);
                        if (p.executeUpdate() == 0) throw new IllegalArgumentException("The stock record no longer exists.");
                    }
                }
                c.commit();
            } catch (Exception exception) {
                c.rollback();
                if (exception instanceof SQLException sqlException) throw sqlException;
                if (exception instanceof RuntimeException runtimeException) throw runtimeException;
                throw new SQLException(exception);
            }
        }
    }

    void deleteStock(long id) throws SQLException {
        try (Connection c = connect()) {
            c.setAutoCommit(false);
            try (PreparedStatement find = c.prepareStatement("SELECT fish_id,kilograms FROM stock_entries WHERE id=?")) {
                find.setLong(1, id);
                try (ResultSet rs = find.executeQuery()) {
                    if (!rs.next()) return;
                    long fishId = rs.getLong(1); double kg = rs.getDouble(2);
                    if (availableWithoutSale(c, fishId, 0) - kg < -0.000001) throw new IllegalArgumentException("This stock is needed to cover recorded sales and cannot be deleted.");
                }
                try (PreparedStatement delete = c.prepareStatement("DELETE FROM stock_entries WHERE id=?")) {
                    delete.setLong(1, id); delete.executeUpdate();
                }
                c.commit();
            } catch (Exception exception) {
                c.rollback();
                if (exception instanceof SQLException sqlException) throw sqlException;
                if (exception instanceof RuntimeException runtimeException) throw runtimeException;
                throw new SQLException(exception);
            }
        }
    }

    void saveSale(long id, String fishName, double kilograms, double unitPrice) throws SQLException {
        String name = cleanFishName(fishName);
        requirePositive(kilograms, "Kilograms sold must be greater than zero.");
        if (!Double.isFinite(unitPrice) || unitPrice < 0) throw new IllegalArgumentException("Selling price must be zero or more.");
        try (Connection c = connect()) {
            c.setAutoCommit(false);
            try {
                long fishId = findFish(c, name);
                if (fishId == 0) throw new IllegalArgumentException("Add stock for this fish type before recording a sale.");
                double available = availableWithoutSale(c, fishId, id);
                if (kilograms > available + 0.000001) throw new IllegalArgumentException(String.format("Only %.2f kg is available for %s.", Math.max(0, available), name));
                if (id == 0) {
                    try (PreparedStatement p = c.prepareStatement("INSERT INTO sales(fish_id,kilograms,unit_price) VALUES(?,?,?)")) {
                        p.setLong(1, fishId); p.setDouble(2, kilograms); p.setDouble(3, unitPrice); p.executeUpdate();
                    }
                } else {
                    try (PreparedStatement p = c.prepareStatement("UPDATE sales SET fish_id=?,kilograms=?,unit_price=? WHERE id=?")) {
                        p.setLong(1, fishId); p.setDouble(2, kilograms); p.setDouble(3, unitPrice); p.setLong(4, id);
                        if (p.executeUpdate() == 0) throw new IllegalArgumentException("The sale record no longer exists.");
                    }
                }
                c.commit();
            } catch (Exception exception) {
                c.rollback();
                if (exception instanceof SQLException sqlException) throw sqlException;
                if (exception instanceof RuntimeException runtimeException) throw runtimeException;
                throw new SQLException(exception);
            }
        }
    }

    void deleteSale(long id) throws SQLException {
        try (Connection c = connect(); PreparedStatement p = c.prepareStatement("DELETE FROM sales WHERE id=?")) {
            p.setLong(1, id); p.executeUpdate();
        }
    }

    List<StockBalance> stockBalances() throws SQLException {
        List<StockBalance> result = new ArrayList<>();
        String sql = "SELECT f.name,COALESCE((SELECT SUM(kilograms) FROM stock_entries WHERE fish_id=f.id),0)-COALESCE((SELECT SUM(kilograms) FROM sales WHERE fish_id=f.id),0),COALESCE((SELECT SUM(kilograms) FROM sales WHERE fish_id=f.id),0) FROM fish f ORDER BY f.name COLLATE NOCASE";
        try (Connection c = connect(); Statement s = c.createStatement(); ResultSet rs = s.executeQuery(sql)) {
            while (rs.next()) result.add(new StockBalance(rs.getString(1), rs.getDouble(2), rs.getDouble(3)));
        }
        return result;
    }

    double availableStock() throws SQLException {
        try (Connection c = connect(); Statement s = c.createStatement(); ResultSet rs = s.executeQuery("SELECT COALESCE((SELECT SUM(kilograms) FROM stock_entries),0)-COALESCE((SELECT SUM(kilograms) FROM sales),0)")) {
            return rs.next() ? rs.getDouble(1) : 0;
        }
    }

    double salesToday() throws SQLException {
        try (Connection c = connect(); PreparedStatement p = c.prepareStatement("SELECT COALESCE(SUM(kilograms*unit_price),0) FROM sales WHERE sale_date=?")) {
            p.setString(1, LocalDate.now().toString());
            try (ResultSet rs = p.executeQuery()) { return rs.next() ? rs.getDouble(1) : 0; }
        }
    }

    private static long ensureFish(Connection c, String name) throws SQLException {
        try (PreparedStatement p = c.prepareStatement("INSERT INTO fish(name) VALUES(?) ON CONFLICT(name) DO NOTHING")) { p.setString(1, name); p.executeUpdate(); }
        return findFish(c, name);
    }

    private static long findFish(Connection c, String name) throws SQLException {
        try (PreparedStatement p = c.prepareStatement("SELECT id FROM fish WHERE name=?")) {
            p.setString(1, name);
            try (ResultSet rs = p.executeQuery()) { return rs.next() ? rs.getLong(1) : 0; }
        }
    }

    /** Available stock excluding a particular sale, useful when validating sale edits. */
    private static double availableWithoutSale(Connection c, long fishId, long excludedSaleId) throws SQLException {
        String sql = "SELECT COALESCE((SELECT SUM(kilograms) FROM stock_entries WHERE fish_id=?),0)-COALESCE((SELECT SUM(kilograms) FROM sales WHERE fish_id=? AND id<>?),0)";
        try (PreparedStatement p = c.prepareStatement(sql)) {
            p.setLong(1, fishId); p.setLong(2, fishId); p.setLong(3, excludedSaleId);
            try (ResultSet rs = p.executeQuery()) { return rs.next() ? rs.getDouble(1) : 0; }
        }
    }

    private static double stockQuantity(Connection c, long fishId, long entryId) throws SQLException {
        try (PreparedStatement p = c.prepareStatement("SELECT COALESCE(SUM(kilograms),0) FROM stock_entries WHERE fish_id=? AND id<>?")) {
            p.setLong(1, fishId); p.setLong(2, entryId);
            try (ResultSet rs = p.executeQuery()) { return rs.next() ? rs.getDouble(1) : 0; }
        }
    }

    private static String cleanFishName(String name) {
        String clean = name == null ? "" : name.trim();
        if (clean.isBlank()) throw new IllegalArgumentException("Enter a fish type.");
        if (clean.length() > 80) throw new IllegalArgumentException("Fish type must be 80 characters or fewer.");
        return clean;
    }

    private static void requirePositive(double value, String message) {
        if (!Double.isFinite(value) || value <= 0) throw new IllegalArgumentException(message);
    }

    record StockEntry(long id, String date, String fishType, String kind, double kilograms) { }
    record Sale(long id, String date, String fishType, double kilograms, double unitPrice, double total) { }
    record StockBalance(String fishType, double available, double sold) { }
}
