package com.sports.saas;

import com.sports.common.web.BusinessException;
import com.sports.saas.config.SaasProperties;
import com.sports.saas.service.SaasUploadScanner;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.*;

/** 地区入驻压缩包安全扫描：zip slip、白名单、magic、本系统 schema 签名。 */
class SaasUploadScannerTest {

    @TempDir
    Path temp;

    private final SaasProperties properties = new SaasProperties();
    private final SaasUploadScanner scanner = new SaasUploadScanner(properties);

    private Path zipOf(String entryName, byte[] content) throws Exception {
        Path zip = temp.resolve("in_" + System.nanoTime() + ".zip");
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(zip))) {
            zos.putNextEntry(new ZipEntry(entryName));
            zos.write(content);
            zos.closeEntry();
        }
        return zip;
    }

    private byte[] validSqliteBytes() throws Exception {
        Path db = temp.resolve("src_" + System.nanoTime() + ".db");
        try (Connection con = DriverManager.getConnection("jdbc:sqlite:" + db.toString().replace("\\", "/"));
             Statement st = con.createStatement()) {
            st.execute("CREATE TABLE sports_meet (id INTEGER PRIMARY KEY, name TEXT)");
            st.execute("CREATE TABLE sys_user (id INTEGER PRIMARY KEY, username TEXT)");
            st.execute("CREATE TABLE athlete (id INTEGER PRIMARY KEY, number TEXT)");
            st.execute("INSERT INTO sports_meet VALUES (1, '测试运动会')");
        }
        return Files.readAllBytes(db);
    }

    @Test
    void acceptsValidSportsDatabaseAndLogs() throws Exception {
        Path zip = zipOf("db/sports_meet.db", validSqliteBytes());
        Path out = temp.resolve("extract_ok");
        var res = scanner.scan(zip, out);
        assertTrue(res.signatureOk());
        assertEquals(1, res.dbFileCount());
        assertTrue(Files.exists(out.resolve("db/sports_meet.db")));
    }

    @Test
    void rejectsZipSlip() throws Exception {
        Path zip = zipOf("../escape.db", validSqliteBytes());
        assertThrows(BusinessException.class, () -> scanner.scan(zip, temp.resolve("extract_slip")));
    }

    @Test
    void rejectsExecutableExtension() throws Exception {
        Path zip = temp.resolve("exe.zip");
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(zip))) {
            zos.putNextEntry(new ZipEntry("db/sports_meet.db"));
            zos.write(validSqliteBytes());
            zos.closeEntry();
            zos.putNextEntry(new ZipEntry("run.exe"));
            zos.write("MZ".getBytes(StandardCharsets.US_ASCII));
            zos.closeEntry();
        }
        assertThrows(BusinessException.class, () -> scanner.scan(zip, temp.resolve("extract_exe")));
    }

    @Test
    void rejectsFakeSqliteMagic() throws Exception {
        Path zip = zipOf("db/sports_meet.db", "SQLite format 3\0 fake".replace("SQLite", "Xqlite")
                .getBytes(StandardCharsets.US_ASCII));
        assertThrows(BusinessException.class, () -> scanner.scan(zip, temp.resolve("extract_magic")));
    }

    @Test
    void rejectsUnrelatedDatabaseSignature() throws Exception {
        Path db = temp.resolve("other_" + System.nanoTime() + ".db");
        try (Connection con = DriverManager.getConnection("jdbc:sqlite:" + db.toString().replace("\\", "/"));
             Statement st = con.createStatement()) {
            st.execute("CREATE TABLE shop_order (id INTEGER PRIMARY KEY)");
        }
        Path zip = zipOf("db/other.db", Files.readAllBytes(db));
        assertThrows(BusinessException.class, () -> scanner.scan(zip, temp.resolve("extract_sig")));
    }

    @Test
    void rejectsNonZip() throws Exception {
        Path fake = temp.resolve("fake.zip");
        Files.write(fake, "not a zip at all".getBytes(StandardCharsets.UTF_8));
        assertThrows(BusinessException.class, () -> scanner.scan(fake, temp.resolve("extract_nonzip")));
    }
}
