import java.sql.*;
import java.util.ArrayList;
import java.util.List;
import java.util.Scanner;

/**
 * Point of Sale (POS) System - Console CRUD application using Java + SQLite (JDBC).
 *
 * CRUD     : Products (add, view/search, update, delete)
 * Computation (checkout): line subtotals, discount, VAT, grand total, change.
 */
public class PosSystem {

    private static final String DB_URL = "jdbc:sqlite:pos.db";
    private static final double VAT_RATE = 0.12; // 12% tax added on top of the discounted subtotal

    private static final Scanner sc = new Scanner(System.in);

    /** One line in the shopping cart. */
    private static class CartItem {
        int productId;
        String name;
        double price;
        int qty;

        CartItem(int productId, String name, double price, int qty) {
            this.productId = productId;
            this.name = name;
            this.price = price;
            this.qty = qty;
        }

        double subtotal() { return round2(price * qty); }
    }

    // ---------------------------------------------------------------- main
    public static void main(String[] args) {
        try (Connection con = DriverManager.getConnection(DB_URL)) {
            createTables(con);
            boolean running = true;
            while (running) {
                printMenu();
                int choice = readInt("Choose an option: ", 1, 9);
                System.out.println();
                switch (choice) {
                    case 1: addProduct(con); break;
                    case 2: viewProducts(con); break;
                    case 3: searchProduct(con); break;
                    case 4: updateProduct(con); break;
                    case 5: deleteProduct(con); break;
                    case 6: newSale(con); break;
                    case 7: viewSales(con); break;
                    case 8: salesSummary(con); break;
                    case 9: running = false; System.out.println("Goodbye!"); break;
                }
            }
        } catch (SQLException e) {
            System.out.println("Database error: " + e.getMessage());
            System.out.println("Make sure the sqlite-jdbc jar is on the classpath.");
        }
    }

    // ---------------------------------------------------------------- setup
    private static void createTables(Connection con) throws SQLException {
        try (Statement st = con.createStatement()) {
            st.execute("CREATE TABLE IF NOT EXISTS products ("
                    + "id INTEGER PRIMARY KEY AUTOINCREMENT,"
                    + "name TEXT NOT NULL,"
                    + "price REAL NOT NULL,"
                    + "stock INTEGER NOT NULL)");
            st.execute("CREATE TABLE IF NOT EXISTS sales ("
                    + "id INTEGER PRIMARY KEY AUTOINCREMENT,"
                    + "sale_date TEXT NOT NULL DEFAULT (datetime('now','localtime')),"
                    + "subtotal REAL NOT NULL,"
                    + "discount REAL NOT NULL,"
                    + "vat REAL NOT NULL,"
                    + "total REAL NOT NULL,"
                    + "payment REAL NOT NULL,"
                    + "change_amt REAL NOT NULL)");
            // product name is copied into the sale so history survives product deletion
            st.execute("CREATE TABLE IF NOT EXISTS sale_items ("
                    + "id INTEGER PRIMARY KEY AUTOINCREMENT,"
                    + "sale_id INTEGER NOT NULL,"
                    + "product_name TEXT NOT NULL,"
                    + "price REAL NOT NULL,"
                    + "qty INTEGER NOT NULL,"
                    + "line_total REAL NOT NULL)");
        }
    }

    private static void printMenu() {
        System.out.println("\n=====================================");
        System.out.println("        POINT OF SALE SYSTEM");
        System.out.println("=====================================");
        System.out.println("1. Add product");
        System.out.println("2. View all products");
        System.out.println("3. Search product");
        System.out.println("4. Update product");
        System.out.println("5. Delete product");
        System.out.println("6. New sale (checkout)");
        System.out.println("7. View sales history");
        System.out.println("8. Sales summary");
        System.out.println("9. Exit");
        System.out.println("-------------------------------------");
    }

    // ---------------------------------------------------------------- CREATE
    private static void addProduct(Connection con) {
        System.out.println("--- Add Product ---");
        String name = readNonEmpty("Product name: ");
        double price = readDouble("Price: ", 0.01, 1_000_000);
        int stock = readInt("Stock quantity: ", 0, 1_000_000);

        try (PreparedStatement ps = con.prepareStatement(
                "INSERT INTO products(name, price, stock) VALUES(?,?,?)")) {
            ps.setString(1, name);
            ps.setDouble(2, price);
            ps.setInt(3, stock);
            ps.executeUpdate();
            System.out.println("[SUCCESS] Product added.");
        } catch (SQLException e) {
            System.out.println("[ERROR] Could not add product: " + e.getMessage());
        }
    }

    // ---------------------------------------------------------------- READ
    private static void viewProducts(Connection con) {
        System.out.println("--- All Products ---");
        try (Statement st = con.createStatement();
             ResultSet rs = st.executeQuery("SELECT * FROM products ORDER BY id")) {
            printProducts(rs);
        } catch (SQLException e) {
            System.out.println("[ERROR] Could not read products: " + e.getMessage());
        }
    }

    private static void searchProduct(Connection con) {
        System.out.println("--- Search Product ---");
        String keyword = readNonEmpty("Enter product name (or part of it): ");
        try (PreparedStatement ps = con.prepareStatement(
                "SELECT * FROM products WHERE name LIKE ? ORDER BY id")) {
            ps.setString(1, "%" + keyword + "%");
            try (ResultSet rs = ps.executeQuery()) {
                printProducts(rs);
            }
        } catch (SQLException e) {
            System.out.println("[ERROR] Search failed: " + e.getMessage());
        }
    }

    private static void printProducts(ResultSet rs) throws SQLException {
        String line = "+------+--------------------------+------------+--------+";
        System.out.println(line);
        System.out.printf("| %-4s | %-24s | %-10s | %-6s |%n", "ID", "Product", "Price", "Stock");
        System.out.println(line);
        int count = 0;
        while (rs.next()) {
            System.out.printf("| %-4d | %-24s | %10.2f | %6d |%n",
                    rs.getInt("id"), cut(rs.getString("name"), 24),
                    rs.getDouble("price"), rs.getInt("stock"));
            count++;
        }
        System.out.println(line);
        System.out.println(count == 0 ? "No records found." : count + " record(s) found.");
    }

    // ---------------------------------------------------------------- UPDATE
    private static void updateProduct(Connection con) {
        System.out.println("--- Update Product ---");
        int id = readInt("Enter product ID to update: ", 1, Integer.MAX_VALUE);

        try (PreparedStatement ps = con.prepareStatement("SELECT * FROM products WHERE id = ?")) {
            ps.setInt(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    System.out.println("[ERROR] No product found with ID " + id + ".");
                    return;
                }
                String name = rs.getString("name");
                double price = rs.getDouble("price");
                int stock = rs.getInt("stock");

                System.out.println("(Press ENTER to keep the current value)");
                String in = readOptional("Name [" + name + "]: ");
                if (!in.isEmpty()) name = in;

                while (true) {
                    in = readOptional("Price [" + price + "]: ");
                    if (in.isEmpty()) break;
                    try {
                        double v = Double.parseDouble(in);
                        if (v > 0 && v <= 1_000_000) { price = v; break; }
                    } catch (NumberFormatException ignored) { }
                    System.out.println("Invalid price. Enter a number greater than 0.");
                }

                while (true) {
                    in = readOptional("Stock [" + stock + "]: ");
                    if (in.isEmpty()) break;
                    try {
                        int v = Integer.parseInt(in);
                        if (v >= 0 && v <= 1_000_000) { stock = v; break; }
                    } catch (NumberFormatException ignored) { }
                    System.out.println("Invalid stock. Enter a whole number, 0 or higher.");
                }

                try (PreparedStatement up = con.prepareStatement(
                        "UPDATE products SET name=?, price=?, stock=? WHERE id=?")) {
                    up.setString(1, name);
                    up.setDouble(2, price);
                    up.setInt(3, stock);
                    up.setInt(4, id);
                    up.executeUpdate();
                    System.out.println("[SUCCESS] Product #" + id + " updated.");
                }
            }
        } catch (SQLException e) {
            System.out.println("[ERROR] Could not update product: " + e.getMessage());
        }
    }

    // ---------------------------------------------------------------- DELETE
    private static void deleteProduct(Connection con) {
        System.out.println("--- Delete Product ---");
        int id = readInt("Enter product ID to delete: ", 1, Integer.MAX_VALUE);
        String confirm = readOptional("Delete product #" + id + "? (y/n): ");
        if (!confirm.equalsIgnoreCase("y")) {
            System.out.println("Deletion cancelled.");
            return;
        }
        try (PreparedStatement ps = con.prepareStatement("DELETE FROM products WHERE id = ?")) {
            ps.setInt(1, id);
            if (ps.executeUpdate() > 0) System.out.println("[SUCCESS] Product #" + id + " deleted.");
            else System.out.println("[ERROR] No product found with ID " + id + ".");
        } catch (SQLException e) {
            System.out.println("[ERROR] Could not delete product: " + e.getMessage());
        }
    }

    // ---------------------------------------------------------------- CHECKOUT (computation)
    private static void newSale(Connection con) {
        System.out.println("--- New Sale ---");
        List<CartItem> cart = new ArrayList<>();

        // 1. Build the cart
        while (true) {
            String in = readOptional("Enter product ID (or press ENTER to finish): ");
            if (in.isEmpty()) break;

            int pid;
            try {
                pid = Integer.parseInt(in);
            } catch (NumberFormatException e) {
                System.out.println("Invalid ID.");
                continue;
            }

            try (PreparedStatement ps = con.prepareStatement("SELECT * FROM products WHERE id = ?")) {
                ps.setInt(1, pid);
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next()) {
                        System.out.println("[ERROR] Product not found.");
                        continue;
                    }
                    String name = rs.getString("name");
                    double price = rs.getDouble("price");
                    int stock = rs.getInt("stock");

                    // stock already reserved by items in this cart
                    int inCart = 0;
                    for (CartItem c : cart) if (c.productId == pid) inCart += c.qty;
                    int available = stock - inCart;

                    if (available <= 0) {
                        System.out.println("[ERROR] " + name + " is out of stock.");
                        continue;
                    }
                    System.out.println(name + " - " + String.format("%.2f", price)
                            + " (available: " + available + ")");
                    int qty = readInt("Quantity: ", 1, available);

                    boolean merged = false;
                    for (CartItem c : cart) {
                        if (c.productId == pid) { c.qty += qty; merged = true; break; }
                    }
                    if (!merged) cart.add(new CartItem(pid, name, price, qty));
                    System.out.println("Added. Items in cart: " + cart.size());
                }
            } catch (SQLException e) {
                System.out.println("[ERROR] " + e.getMessage());
            }
        }

        if (cart.isEmpty()) {
            System.out.println("Cart is empty. Sale cancelled.");
            return;
        }

        // 2. Computation: subtotal -> discount -> VAT -> total
        double subtotal = 0;
        for (CartItem c : cart) subtotal += c.subtotal();
        subtotal = round2(subtotal);

        double discountPct = readDouble("Discount percent (0 for none): ", 0, 100);
        double discount = round2(subtotal * discountPct / 100.0);
        double afterDiscount = round2(subtotal - discount);
        double vat = round2(afterDiscount * VAT_RATE);
        double total = round2(afterDiscount + vat);

        System.out.printf("%nAmount due: %.2f%n", total);

        // 3. Payment & change
        double payment;
        while (true) {
            payment = readDouble("Cash received: ", 0, 100_000_000);
            if (payment >= total) break;
            System.out.printf("[ERROR] Insufficient payment. Short by %.2f%n", total - payment);
        }
        double change = round2(payment - total);

        // 4. Save the sale and deduct stock in a single transaction
        int saleId;
        try {
            con.setAutoCommit(false);
            try (PreparedStatement ps = con.prepareStatement(
                    "INSERT INTO sales(subtotal, discount, vat, total, payment, change_amt) VALUES(?,?,?,?,?,?)",
                    Statement.RETURN_GENERATED_KEYS)) {
                ps.setDouble(1, subtotal);
                ps.setDouble(2, discount);
                ps.setDouble(3, vat);
                ps.setDouble(4, total);
                ps.setDouble(5, payment);
                ps.setDouble(6, change);
                ps.executeUpdate();
                try (ResultSet keys = ps.getGeneratedKeys()) {
                    keys.next();
                    saleId = keys.getInt(1);
                }
            }
            try (PreparedStatement item = con.prepareStatement(
                    "INSERT INTO sale_items(sale_id, product_name, price, qty, line_total) VALUES(?,?,?,?,?)");
                 PreparedStatement stock = con.prepareStatement(
                    "UPDATE products SET stock = stock - ? WHERE id = ? AND stock >= ?")) {
                for (CartItem c : cart) {
                    item.setInt(1, saleId);
                    item.setString(2, c.name);
                    item.setDouble(3, c.price);
                    item.setInt(4, c.qty);
                    item.setDouble(5, c.subtotal());
                    item.executeUpdate();

                    stock.setInt(1, c.qty);
                    stock.setInt(2, c.productId);
                    stock.setInt(3, c.qty);
                    if (stock.executeUpdate() == 0) {
                        throw new SQLException("Not enough stock for " + c.name);
                    }
                }
            }
            con.commit();
        } catch (SQLException e) {
            try { con.rollback(); } catch (SQLException ignored) { }
            System.out.println("[ERROR] Sale failed and was cancelled: " + e.getMessage());
            return;
        } finally {
            try { con.setAutoCommit(true); } catch (SQLException ignored) { }
        }

        // 5. Receipt
        System.out.println("\n[SUCCESS] Sale completed.");
        System.out.println("=====================================");
        System.out.println("            SALES RECEIPT");
        System.out.println("            Sale #" + saleId);
        System.out.println("=====================================");
        System.out.printf("%-18s %5s %8s %9s%n", "Item", "Qty", "Price", "Amount");
        for (CartItem c : cart) {
            System.out.printf("%-18s %5d %8.2f %9.2f%n", cut(c.name, 18), c.qty, c.price, c.subtotal());
        }
        System.out.println("-------------------------------------");
        System.out.printf("%-30s %9.2f%n", "Subtotal:", subtotal);
        System.out.printf("%-30s %9.2f%n", "Discount (" + trimPct(discountPct) + "%):", -discount);
        System.out.printf("%-30s %9.2f%n", "VAT (12%):", vat);
        System.out.printf("%-30s %9.2f%n", "TOTAL:", total);
        System.out.printf("%-30s %9.2f%n", "Cash:", payment);
        System.out.printf("%-30s %9.2f%n", "Change:", change);
        System.out.println("=====================================");
    }

    // ---------------------------------------------------------------- sales reports
    private static void viewSales(Connection con) {
        System.out.println("--- Sales History ---");
        String line = "+------+---------------------+------------+------------+";
        try (Statement st = con.createStatement();
             ResultSet rs = st.executeQuery("SELECT id, sale_date, total, payment FROM sales ORDER BY id DESC")) {
            System.out.println(line);
            System.out.printf("| %-4s | %-19s | %-10s | %-10s |%n", "ID", "Date", "Total", "Paid");
            System.out.println(line);
            int count = 0;
            while (rs.next()) {
                System.out.printf("| %-4d | %-19s | %10.2f | %10.2f |%n",
                        rs.getInt("id"), rs.getString("sale_date"),
                        rs.getDouble("total"), rs.getDouble("payment"));
                count++;
            }
            System.out.println(line);
            System.out.println(count == 0 ? "No sales yet." : count + " sale(s).");
        } catch (SQLException e) {
            System.out.println("[ERROR] Could not read sales: " + e.getMessage());
        }
    }

    private static void salesSummary(Connection con) {
        System.out.println("--- Sales Summary ---");
        String sql = "SELECT COUNT(*) AS n, COALESCE(SUM(total),0) AS revenue, "
                + "COALESCE(AVG(total),0) AS avg_sale FROM sales";
        try (Statement st = con.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            if (rs.next()) {
                System.out.println("Number of sales : " + rs.getInt("n"));
                System.out.printf("Total revenue   : %.2f%n", rs.getDouble("revenue"));
                System.out.printf("Average per sale: %.2f%n", rs.getDouble("avg_sale"));
            }
        } catch (SQLException e) {
            System.out.println("[ERROR] Could not compute summary: " + e.getMessage());
        }
    }

    // ---------------------------------------------------------------- helpers
    private static double round2(double v) {
        return Math.round(v * 100.0) / 100.0;
    }

    private static String trimPct(double p) {
        return p == Math.floor(p) ? String.valueOf((int) p) : String.valueOf(p);
    }

    private static String readOptional(String prompt) {
        System.out.print(prompt);
        return sc.nextLine().trim();
    }

    private static String readNonEmpty(String prompt) {
        while (true) {
            String s = readOptional(prompt);
            if (!s.isEmpty()) return s;
            System.out.println("Input cannot be empty.");
        }
    }

    private static int readInt(String prompt, int min, int max) {
        while (true) {
            String s = readOptional(prompt);
            try {
                int v = Integer.parseInt(s);
                if (v >= min && v <= max) return v;
            } catch (NumberFormatException ignored) { }
            System.out.println("Invalid input. Enter a whole number from " + min
                    + (max == Integer.MAX_VALUE ? " upward." : " to " + max + "."));
        }
    }

    private static double readDouble(String prompt, double min, double max) {
        while (true) {
            String s = readOptional(prompt);
            try {
                double v = Double.parseDouble(s);
                if (v >= min && v <= max) return v;
            } catch (NumberFormatException ignored) { }
            System.out.println("Invalid input. Enter a number from " + min + " to " + max + ".");
        }
    }

    private static String cut(String s, int n) {
        return s.length() <= n ? s : s.substring(0, n - 1) + "~";
    }
}
