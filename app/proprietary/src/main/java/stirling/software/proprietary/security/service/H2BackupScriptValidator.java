package stirling.software.proprietary.security.service;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Accepts only the statements that H2's {@code SCRIPT} command writes into a backup.
 *
 * <p>H2 SQL can run Java code and touch files (aliases, triggers, table engines, {@code FILE_READ}
 * and others), so running an uploaded script is as powerful as running a program. The script is
 * split into tokens first, because a word inside a string value is harmless data while the same
 * word outside one is a command.
 */
final class H2BackupScriptValidator {

    private static final Pattern ALLOWED_STATEMENT =
            Pattern.compile(
                    "(?:CREATE (?:USER|ROLE|SCHEMA|SEQUENCE|DOMAIN|INDEX|UNIQUE|PRIMARY KEY)"
                            + "|CREATE (?:(?:CACHED|MEMORY|LOCAL|GLOBAL|TEMPORARY) )*TABLE"
                            + "|ALTER (?:TABLE|SEQUENCE|DOMAIN|USER|SCHEMA)"
                            + "|DROP (?:TABLE|SEQUENCE|DOMAIN|USER|ROLE|SCHEMA|INDEX)"
                            + "|INSERT INTO|GRANT|COMMENT ON"
                            + "|SET (?:SCHEMA|REFERENTIAL_INTEGRITY|MODE|IGNORECASE|DB_CLOSE_DELAY"
                            + "|DEFAULT_LOCK_TIMEOUT|DEFAULT_TABLE_TYPE|CREATE_BUILD|WRITE_DELAY"
                            + "|RETENTION_TIME|MAX_COMPACT_TIME|MAX_LOG_SIZE|MAX_MEMORY_ROWS"
                            + "|MAX_LENGTH_INPLACE_LOB|CACHE_SIZE|COLLATION|NON_KEYWORDS"
                            + "|OPTIMIZE_REUSE_RESULTS))(?: .*)?");

    /** Written around values too long to fit in an INSERT. The alias target is part of H2. */
    private static final Pattern LARGE_VALUE_HELPER =
            Pattern.compile(
                    "CREATE ALIAS IF NOT EXISTS SYSTEM_COMBINE_(?:"
                            + "CLOB FOR 'org\\.h2\\.command\\.dml\\.ScriptCommand\\.combineClob'"
                            + "|BLOB FOR 'org\\.h2\\.command\\.dml\\.ScriptCommand\\.combineBlob')"
                            + "|CALL SYSTEM_COMBINE_[CB]LOB \\( - 1 \\)"
                            + "|DROP ALIAS IF EXISTS SYSTEM_COMBINE_[CB]LOB");

    private static final Set<String> FORBIDDEN_KEYWORDS =
            Set.of(
                    "ALIAS",
                    "TRIGGER",
                    "AGGREGATE",
                    "LINKED",
                    "ENGINE",
                    "SELECT",
                    "CALL",
                    "EXECUTE",
                    "RUNSCRIPT",
                    "SCRIPT",
                    "BACKUP",
                    "SHUTDOWN");

    // Checked in quoted form too: "FILE_READ"(...) calls the same function.
    private static final Set<String> FORBIDDEN_FUNCTIONS =
            Set.of("FILE_READ", "FILE_WRITE", "CSVREAD", "CSVWRITE", "LINK_SCHEMA");

    private enum Kind {
        WORD,
        IDENTIFIER,
        TEXT,
        SYMBOL
    }

    private record Token(Kind kind, String value) {}

    private H2BackupScriptValidator() {}

    /**
     * @throws IllegalArgumentException if the script holds anything a backup would not
     */
    static void validate(String script) {
        List<Token> statement = new ArrayList<>();
        int i = 0;
        while (i < script.length()) {
            char c = script.charAt(i);
            if (c == ';') {
                checkStatement(statement);
                statement.clear();
                i++;
            } else if (Character.isWhitespace(c)) {
                i++;
            } else if (script.startsWith("--", i)) {
                i = endOfLine(script, i);
            } else if (c == '\'' || c == '"') {
                int end = script.indexOf(c, i + 1);
                if (end < 0) {
                    throw rejected("unterminated quote");
                }
                statement.add(
                        new Token(
                                c == '"' ? Kind.IDENTIFIER : Kind.TEXT,
                                script.substring(i + 1, end)));
                i = end + 1;
            } else if (isWordCharacter(c)) {
                int start = i;
                while (i < script.length() && isWordCharacter(script.charAt(i))) {
                    i++;
                }
                statement.add(
                        new Token(Kind.WORD, script.substring(start, i).toUpperCase(Locale.ROOT)));
            } else if ("(),.+-*:<>=".indexOf(c) >= 0
                    || (c == '&' && script.startsWith("'", i + 1))) {
                // The & is allowed for U&'..' text only: U&".." could spell a forbidden name in
                // escapes. Other comment and quoting styles start with characters refused below.
                statement.add(new Token(Kind.SYMBOL, String.valueOf(c)));
                i++;
            } else {
                throw rejected("unexpected character " + c);
            }
        }
        checkStatement(statement);
    }

    private static void checkStatement(List<Token> statement) {
        if (statement.isEmpty()) {
            return;
        }
        String shape = shapeOf(statement);
        if (LARGE_VALUE_HELPER.matcher(shape).matches()) {
            return;
        }
        if (!ALLOWED_STATEMENT.matcher(shape).matches()) {
            throw rejected("statement type is not part of a backup");
        }
        for (Token token : statement) {
            String name = token.value().toUpperCase(Locale.ROOT);
            boolean forbidden =
                    (token.kind() == Kind.WORD && FORBIDDEN_KEYWORDS.contains(name))
                            || (token.kind() != Kind.TEXT && FORBIDDEN_FUNCTIONS.contains(name));
            if (forbidden) {
                throw rejected(name + " is not allowed");
            }
        }
    }

    /** The statement on one line, with each quoted name or value kept apart from the commands. */
    private static String shapeOf(List<Token> statement) {
        StringBuilder shape = new StringBuilder();
        for (Token token : statement.subList(0, Math.min(statement.size(), 12))) {
            if (!shape.isEmpty()) {
                shape.append(' ');
            }
            shape.append(
                    switch (token.kind()) {
                        case WORD, SYMBOL -> token.value();
                        case IDENTIFIER -> "\"\"";
                        case TEXT -> "'" + token.value().replaceAll("\\s", "_") + "'";
                    });
        }
        return shape.toString();
    }

    private static int endOfLine(String script, int from) {
        int i = from;
        while (i < script.length() && script.charAt(i) != '\n' && script.charAt(i) != '\r') {
            i++;
        }
        return i;
    }

    private static boolean isWordCharacter(char c) {
        return Character.isLetterOrDigit(c) || c == '_';
    }

    private static IllegalArgumentException rejected(String reason) {
        return new IllegalArgumentException("SQL script was rejected: " + reason);
    }
}
