import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.*;

/**
 * RAUTENBACH BANK - Core Banking Application
 * Architecture: Layered (Models, Repositories, Services, Presentation inside a single file for compilation)
 */
public class RautenbachBank {

    // --- UTILITIES & CONFIGURATION ---
    private static final ZoneId SAST_ZONE = ZoneId.of("Africa/Johannesburg");
    private static final DateTimeFormatter DATE_FORMAT = DateTimeFormatter.ofPattern("dd MMM yyyy HH:mm");

    public static String formatCurrency(BigDecimal amount) {
        return String.format("R %,.2f", amount.setScale(2, RoundingMode.HALF_UP));
    }

    public static String formatDate(LocalDateTime dateTime) {
        return dateTime.format(DATE_FORMAT);
    }

    public static String generateAccountNumber() {
        return String.format("%010d", new Random().nextInt(1000000000));
    }

    public static boolean validateSAID(String idNumber) {
        if (idNumber == null || idNumber.length() != 13 || !idNumber.matches("\\d+")) return false;
        int sum = 0;
        boolean alternate = false;
        for (int i = idNumber.length() - 1; i >= 0; i--) {
            int n = Integer.parseInt(idNumber.substring(i, i + 1));
            if (alternate) {
                n *= 2;
                if (n > 9) n = (n % 10) + 1;
            }
            sum += n;
            alternate = !alternate;
        }
        return (sum % 10 == 0);
    }

    // --- EXCEPTIONS ---
    static class BankingException extends RuntimeException {
        private final String errorCode;

        public BankingException(String errorCode, String message) {
            super(message);
            this.errorCode = errorCode;
        }

        public String getErrorCode() { return errorCode; }
        
        @Override
        public String toString() { return "[" + errorCode + "] " + getMessage(); }
    }

    // --- ENUMS ---
    enum KYCStatus { PENDING, VERIFIED, SUSPENDED }
    enum AccountStatus { ACTIVE, FROZEN, CLOSED }
    enum TransactionType { DEPOSIT, WITHDRAWAL, TRANSFER, FEE }

    // --- MODELS ---
    static class Customer {
        private final UUID customerId;
        private String firstName;
        private String lastName;
        private String idNumber;
        private KYCStatus kycStatus;
        private List<String> accountNumbers; // Links to accounts

        public Customer(String firstName, String lastName, String idNumber) {
            this.customerId = UUID.randomUUID();
            this.firstName = firstName;
            this.lastName = lastName;
            this.idNumber = idNumber;
            this.kycStatus = KYCStatus.PENDING; // Default
            this.accountNumbers = new ArrayList<>();
        }

        public UUID getCustomerId() { return customerId; }
        public String getFirstName() { return firstName; }
        public String getLastName() { return lastName; }
        public String getIdNumber() { return idNumber; }
        public KYCStatus getKycStatus() { return kycStatus; }
        public void setKycStatus(KYCStatus status) { this.kycStatus = status; }
        public List<String> getAccountNumbers() { return accountNumbers; }
        public void addAccount(String accountNumber) { this.accountNumbers.add(accountNumber); }
        
        public String getMaskedId() {
            if(idNumber.length() == 13) return idNumber.substring(0, 6) + "****" + idNumber.substring(10);
            return idNumber;
        }
    }

    static abstract class Account {
        protected String accountNumber;
        protected BigDecimal balance;
        protected LocalDateTime openDate;
        protected AccountStatus status;
        protected UUID customerId;

        public Account(UUID customerId) {
            this.accountNumber = generateAccountNumber();
            this.balance = BigDecimal.ZERO;
            this.openDate = LocalDateTime.now(SAST_ZONE);
            this.status = AccountStatus.ACTIVE;
            this.customerId = customerId;
        }

        public String getAccountNumber() { return accountNumber; }
        public BigDecimal getBalance() { return balance; }
        public AccountStatus getStatus() { return status; }
        
        public String getMaskedAccountNumber() {
            return "******" + accountNumber.substring(6);
        }

        public void checkStatus() {
            if (this.status == AccountStatus.FROZEN) throw new BankingException("ERR-005", "Account is frozen.");
            if (this.status == AccountStatus.CLOSED) throw new BankingException("ERR-005", "Account is closed.");
        }

        public void deposit(BigDecimal amount) {
            checkStatus();
            if (amount.compareTo(BigDecimal.ZERO) <= 0) throw new IllegalArgumentException("Amount must be positive.");
            this.balance = this.balance.add(amount);
        }

        public abstract void withdraw(BigDecimal amount);
    }

    static class SavingsAccount extends Account {
        private static final BigDecimal MIN_BALANCE = new BigDecimal("500.00");

        public SavingsAccount(UUID customerId) { super(customerId); }

        @Override
        public void withdraw(BigDecimal amount) {
            checkStatus();
            if (this.balance.subtract(amount).compareTo(MIN_BALANCE) < 0) {
                throw new BankingException("ERR-001", "Insufficient funds. Savings requires R 500.00 minimum balance.");
            }
            this.balance = this.balance.subtract(amount);
        }
        
        @Override
        public String toString() { return "Savings Account: " + getMaskedAccountNumber() + " | Bal: " + formatCurrency(balance); }
    }

    static class CurrentAccount extends Account {
        private static final BigDecimal OVERDRAFT_LIMIT = new BigDecimal("5000.00");

        public CurrentAccount(UUID customerId) { super(customerId); }

        @Override
        public void withdraw(BigDecimal amount) {
            checkStatus();
            BigDecimal availableFunds = this.balance.add(OVERDRAFT_LIMIT);
            if (availableFunds.compareTo(amount) < 0) {
                throw new BankingException("ERR-001", "Insufficient funds. Exceeds R 5,000.00 overdraft limit.");
            }
            this.balance = this.balance.subtract(amount);
        }
        
        @Override
        public String toString() { return "Current Account: " + getMaskedAccountNumber() + " | Bal: " + formatCurrency(balance); }
    }

    static class Transaction {
        private final UUID transactionId;
        private final String accountNumber;
        private final TransactionType type;
        private final BigDecimal amount;
        private final LocalDateTime timestamp;
        private final BigDecimal balanceAfter;

        public Transaction(String accountNumber, TransactionType type, BigDecimal amount, BigDecimal balanceAfter) {
            this.transactionId = UUID.randomUUID();
            this.accountNumber = accountNumber;
            this.type = type;
            this.amount = amount;
            this.balanceAfter = balanceAfter;
            this.timestamp = LocalDateTime.now(SAST_ZONE);
        }
        
        @Override
        public String toString() {
            return formatDate(timestamp) + " | " + type + " | " + formatCurrency(amount) + " | Bal: " + formatCurrency(balanceAfter);
        }
    }

    // --- REPOSITORIES (In-Memory) ---
    static class Database {
        static Map<UUID, Customer> customers = new HashMap<>();
        static Map<String, Account> accounts = new HashMap<>();
        static List<Transaction> transactions = new ArrayList<>();
    }

    // --- SERVICES ---
    static class BankService {
        
        public Customer registerCustomer(String firstName, String lastName, String idNumber) {
            if (!validateSAID(idNumber)) {
                throw new BankingException("ERR-011", "Invalid South African ID Number.");
            }
            Customer customer = new Customer(firstName, lastName, idNumber);
            // Simulate auto-verification for prototype purposes
            customer.setKycStatus(KYCStatus.VERIFIED); 
            Database.customers.put(customer.getCustomerId(), customer);
            return customer;
        }

        public Account openAccount(UUID customerId, String type) {
            Customer customer = Database.customers.get(customerId);
            if (customer == null) throw new BankingException("ERR-003", "Customer not found.");
            if (customer.getKycStatus() != KYCStatus.VERIFIED) throw new BankingException("ERR-008", "KYC not verified. Cannot open account.");

            Account account;
            if (type.equalsIgnoreCase("SAVINGS")) {
                account = new SavingsAccount(customerId);
            } else if (type.equalsIgnoreCase("CURRENT")) {
                account = new CurrentAccount(customerId);
            } else {
                throw new IllegalArgumentException("Invalid account type.");
            }

            Database.accounts.put(account.getAccountNumber(), account);
            customer.addAccount(account.getAccountNumber());
            return account;
        }

        public void processDeposit(String accountNumber, BigDecimal amount) {
            Account account = Database.accounts.get(accountNumber);
            if (account == null) throw new BankingException("ERR-002", "Account not found.");
            
            account.deposit(amount);
            Database.transactions.add(new Transaction(accountNumber, TransactionType.DEPOSIT, amount, account.getBalance()));
        }

        public void processWithdrawal(String accountNumber, BigDecimal amount) {
            Account account = Database.accounts.get(accountNumber);
            if (account == null) throw new BankingException("ERR-002", "Account not found.");
            
            account.withdraw(amount);
            Database.transactions.add(new Transaction(accountNumber, TransactionType.WITHDRAWAL, amount, account.getBalance()));
        }
        
        public List<Account> getCustomerAccounts(UUID customerId) {
            Customer customer = Database.customers.get(customerId);
            if (customer == null) throw new BankingException("ERR-003", "Customer not found.");
            
            List<Account> custAccounts = new ArrayList<>();
            for(String accNum : customer.getAccountNumbers()) {
                custAccounts.add(Database.accounts.get(accNum));
            }
            return custAccounts;
        }
        
        public void printStatement(String accountNumber) {
            Account account = Database.accounts.get(accountNumber);
            if (account == null) throw new BankingException("ERR-002", "Account not found.");
            
            System.out.println("\n--- STATEMENT FOR ACCOUNT: " + account.getMaskedAccountNumber() + " ---");
            for (Transaction t : Database.transactions) {
                if (t.accountNumber.equals(accountNumber)) {
                    System.out.println(t.toString());
                }
            }
            System.out.println("----------------------------------------\n");
        }
    }

    // --- PRESENTATION / CLI (Main Application Loop) ---
    public static void main(String[] args) {
        BankService service = new BankService();
        Scanner scanner = new Scanner(System.in);
        UUID currentUserId = null;

        System.out.println("=========================================");
        System.out.println("   WELCOME TO RAUTENBACH BANKING SYS");
        System.out.println("=========================================");

        while (true) {
            try {
                System.out.println("\n1. Register New Customer");
                System.out.println("2. Login (via Customer ID)");
                if (currentUserId != null) {
                    System.out.println("3. Open New Account");
                    System.out.println("4. View My Accounts");
                    System.out.println("5. Deposit Funds");
                    System.out.println("6. Withdraw Funds");
                    System.out.println("7. View Statement");
                    System.out.println("8. Logout");
                }
                System.out.println("0. Exit");
                System.out.print("Select an option: ");
                
                String choice = scanner.nextLine();

                if (choice.equals("0")) {
                    System.out.println("Thank you for banking with Rautenbach Bank. Goodbye!");
                    break;
                }

                if (choice.equals("1")) {
                    System.out.print("First Name: "); String fn = scanner.nextLine();
                    System.out.print("Last Name: "); String ln = scanner.nextLine();
                    System.out.print("SA ID Number: "); String id = scanner.nextLine();
                    
                    Customer c = service.registerCustomer(fn, ln, id);
                    System.out.println("Registration successful! Your Customer ID is: " + c.getCustomerId());
                } 
                else if (choice.equals("2")) {
                    System.out.print("Enter Customer ID UUID: ");
                    try {
                        UUID id = UUID.fromString(scanner.nextLine());
                        if (Database.customers.containsKey(id)) {
                            currentUserId = id;
                            System.out.println("Login successful. Welcome, " + Database.customers.get(id).getFirstName());
                        } else {
                            System.out.println("Customer not found.");
                        }
                    } catch (IllegalArgumentException e) {
                        System.out.println("Invalid UUID format.");
                    }
                }
                else if (choice.equals("8") && currentUserId != null) {
                    currentUserId = null;
                    System.out.println("Logged out successfully.");
                }
                else if (currentUserId != null) {
                    // Authenticated Actions
                    switch (choice) {
                        case "3":
                            System.out.print("Account Type (SAVINGS/CURRENT): ");
                            String type = scanner.nextLine();
                            Account acc = service.openAccount(currentUserId, type);
                            System.out.println("Account opened! Account Number: " + acc.getAccountNumber());
                            break;
                        case "4":
                            List<Account> accounts = service.getCustomerAccounts(currentUserId);
                            if(accounts.isEmpty()) System.out.println("No accounts found.");
                            for (Account a : accounts) System.out.println("- " + a.getAccountNumber() + " (" + a.getClass().getSimpleName() + ") Balance: " + formatCurrency(a.getBalance()));
                            break;
                        case "5":
                            System.out.print("Enter full 10-digit Account Number: ");
                            String depAcc = scanner.nextLine();
                            System.out.print("Enter Amount to Deposit (ZAR): ");
                            BigDecimal depAmt = new BigDecimal(scanner.nextLine());
                            service.processDeposit(depAcc, depAmt);
                            System.out.println("Deposit successful.");
                            break;
                        case "6":
                            System.out.print("Enter full 10-digit Account Number: ");
                            String witAcc = scanner.nextLine();
                            System.out.print("Enter Amount to Withdraw (ZAR): ");
                            BigDecimal witAmt = new BigDecimal(scanner.nextLine());
                            service.processWithdrawal(witAcc, witAmt);
                            System.out.println("Withdrawal successful.");
                            break;
                        case "7":
                            System.out.print("Enter full 10-digit Account Number: ");
                            String stmtAcc = scanner.nextLine();
                            service.printStatement(stmtAcc);
                            break;
                        default:
                            System.out.println("Invalid option.");
                    }
                } else {
                    System.out.println("Please login first to access this option.");
                }

            } catch (BankingException e) {
                // Application Rules Enforcement - Friendly output
                System.err.println("\n[SYSTEM ALERT]: " + e.toString());
            } catch (NumberFormatException e) {
                System.err.println("\n[INPUT ERROR]: Please enter a valid number.");
            } catch (Exception e) {
                // Catch-all to prevent raw exceptions from exposing stack trace to users
                System.err.println("\n[SYSTEM ERROR]: An unexpected error occurred. Please contact Rautenbach Bank support.");
                // In a real application, we would log 'e' to a secure file here.
            }
        }
        scanner.close();
    }
}