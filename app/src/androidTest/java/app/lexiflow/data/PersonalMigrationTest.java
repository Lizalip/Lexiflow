package app.lexiflow.data;

import android.content.Context;
import android.database.DatabaseUtils;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteException;
import android.database.sqlite.SQLiteOpenHelper;
import androidx.sqlite.db.SupportSQLiteDatabase;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import static app.lexiflow.data.MasteryState.Direction.FOREIGN_TO_RU;
import static app.lexiflow.data.MasteryState.Direction.RU_TO_FOREIGN;
import static app.lexiflow.data.MasteryState.Kind.CHOICE;
import static app.lexiflow.data.MasteryState.Kind.WRITTEN_TRANSLATION;
import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class PersonalMigrationTest {
    private final Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
    private final String name = "personal-migration-" + UUID.randomUUID() + ".sqlite";
    private static final LocalDate DAY = LocalDate.of(2026, 11, 29);
    private static final String[] LEGACY_QUERIES = {
        "SELECT * FROM saved ORDER BY id",
        "SELECT id,name FROM collections ORDER BY id",
        "SELECT * FROM members ORDER BY collectionId,savedId",
        "SELECT * FROM cards ORDER BY id",
        "SELECT * FROM review_events ORDER BY id",
        "SELECT * FROM sqlite_sequence ORDER BY name"
    };

    @After public void deleteFixture() {
        context.deleteDatabase(name);
    }

    @Test public void migratesExportedV1AndPreservesEveryLegacyRow() throws Exception {
        var before = new LinkedHashMap<String, String>();
        try (var fixture = legacyDatabase(1)) {
            var old = fixture.getWritableDatabase();
            old.execSQL("INSERT INTO saved VALUES (7,'stable-en','sense-en','Cat','кошка','кот','note'),"
                    + "(8,'stable-ru','','лук','bow, onion','','personal')");
            old.execSQL("INSERT INTO collections VALUES (9,'Words')");
            old.execSQL("INSERT INTO members VALUES (9,7),(9,8)");
            old.execSQL("INSERT INTO cards VALUES (10,7,0,1700000123456,17),(11,7,1,1700000654321,21),"
                    + "(12,NULL,0,1700000000000,30)");
            old.execSQL("INSERT INTO review_events VALUES (13,10,1600000123456,2),(14,12,1600000000000,1)");
            assertEquals(1, old.getVersion());
            for (String query : LEGACY_QUERIES) {
                try (var rows = old.rawQuery(query, null)) {
                    before.put(query, dumpRows(rows));
                }
            }
        }

        var room = PersonalDatabase.builder(context, name).build();
        try {
            var migrated = room.getOpenHelper().getWritableDatabase();
            assertEquals(3, migrated.getVersion());
            for (Map.Entry<String, String> expected : before.entrySet()) {
                try (var rows = migrated.query(expected.getKey())) {
                    assertEquals(expected.getKey(), expected.getValue(), dumpRows(rows));
                }
            }
            assertNoForeignKeyErrors(migrated);
            var journal = room.study();
            assertEquals("en", journal.storedScope(7).targetLang);
            assertEquals("en", journal.storedScope(8).targetLang);
            assertEquals("en", room.library().collections().get(0).targetLang);
            assertNull(journal.resolveScope(8, new LocalDictionaryRepository(context)).foreignLemma);
            assertNull(journal.storedMastery(7));
            assertEquals(MasteryState.EMPTY, journal.mastery(7));
            assertEquals(0, count(migrated, "study_attempts"));
        } finally {
            room.close();
        }
        var reopened = PersonalDatabase.builder(context, name).build();
        try {
            assertEquals(2, reopened.library().savedCount());
            assertEquals(2, reopened.library().reviewCount());
        } finally {
            reopened.close();
        }
    }

    private static String dumpRows(android.database.Cursor cursor) {
        var result = new StringBuilder();
        while (cursor.moveToNext()) DatabaseUtils.dumpCurrentRow(cursor,result);
        return result.toString();
    }

    @Test public void migratesExportedV2WithItsMasteryAndAnswerHistory() throws Exception {
        try (var fixture = legacyDatabase(2)) {
            var old = fixture.getWritableDatabase();
            old.execSQL("INSERT INTO saved VALUES (7,'entry','sense','Cat','кот','custom','note')");
            old.execSQL("INSERT INTO saved_scope VALUES (7,'en','en','entry','cat')");
            old.execSQL("INSERT INTO mastery VALUES (7,12,1,1,1,2)");
            old.execSQL("INSERT INTO study_sessions VALUES ('session','en',100)");
            old.execSQL("INSERT INTO study_questions VALUES ('session','question',7,'entry','sense','en',"
                    + "'cat','CHOICE','FOREIGN_TO_RU','cat','кот')");
            old.execSQL("INSERT INTO study_attempts VALUES ('attempt','session','question','кот',1,101,'2026-11-29')");
            old.execSQL("INSERT INTO collections VALUES (2,'Words')");
            old.execSQL("INSERT INTO members VALUES (2,7)");
        }
        var room = PersonalDatabase.builder(context, name).build();
        try {
            var db = room.getOpenHelper().getWritableDatabase();
            assertEquals(3, db.getVersion());
            assertNoForeignKeyErrors(db);
            var journal = room.study();
            assertEquals(new MasteryState(12,true,true,true,2),journal.mastery(7));
            assertTrue(journal.attempt("attempt").correct);
            assertNull(journal.question("session","question").cardId);
            assertNull(journal.session("session").closedAt);
            assertEquals(1,journal.activityDays("2026-11-29","2026-11-29","en").get(0).answers);
            assertEquals(1,room.library().collectionSize(2));
            assertEquals("note",room.library().saved().get(0).note);
        } finally {
            room.close();
        }
    }

    @Test public void exactDictionaryIdsResolveWithoutGuessingRussianLemmas() {
        try (var db = SQLiteDatabase.create(null)) {
            db.execSQL("CREATE TABLE entry(id TEXT PRIMARY KEY, spelling TEXT, language TEXT, search_key TEXT)");
            db.execSQL("CREATE TABLE sense(id TEXT PRIMARY KEY, entry_id TEXT)");
            db.execSQL("CREATE TABLE translation(sense_id TEXT, wording TEXT, language TEXT)");
            db.execSQL("INSERT INTO entry VALUES ('stable-en','Cat','en','cat'),('stable-ru','лук','ru','лук')");
            db.execSQL("INSERT INTO sense VALUES ('sense-en','stable-en'),('sense-ru','stable-ru'),('other','stable-ru')");
            db.execSQL("INSERT INTO translation VALUES ('sense-ru','Cat','en'),('other','onion','en')");
            var expected = new LocalDictionaryRepository.StudySubject("en", "stable-en", "cat");
            assertEquals(expected, LocalDictionaryRepository.studySubject(db, true, "stable-en", "sense-en", "en"));
            assertNull(LocalDictionaryRepository.studySubject(db, true, "stable-en", "sense-ru", "en"));
            var russian = new LocalDictionaryRepository.StudySubject("ru", "stable-en", "cat");
            assertEquals(russian, LocalDictionaryRepository.studySubject(db, true, "stable-ru", "sense-ru", "en"));
            var unresolved = new LocalDictionaryRepository.StudySubject("ru", null, null);
            assertEquals(unresolved, LocalDictionaryRepository.studySubject(db, true, "stable-ru", "", "en"));
            db.execSQL("INSERT INTO entry VALUES ('homograph','cat','en','cat')");
            assertEquals(unresolved, LocalDictionaryRepository.studySubject(db, true, "stable-ru", "sense-ru", "en"));
            db.execSQL("INSERT INTO entry VALUES ('stable-de','Katze','de','katze')");
            db.execSQL("INSERT INTO sense VALUES ('sense-de','stable-de')");
            assertEquals(new LocalDictionaryRepository.StudySubject("de","stable-de","Katze"),
                    LocalDictionaryRepository.studySubject(db,true,"stable-de","sense-de","de"));
            assertNull(LocalDictionaryRepository.studySubject(db,true,"stable-de","sense-de","en"));
            assertNull(LocalDictionaryRepository.studySubject(db,true,"stable-en","sense-en","de"));
        }
    }

    @Test public void verifiesAnswersAgainstSnapshotAndRejectsConflictingCommands() {
        StudyJournal.Answer answer;
        var room = PersonalDatabase.builder(context, name).build();
        try {
            var journal = room.study();
            var dictionary = new LocalDictionaryRepository(context);
            long saved = saveResolved(room);
            var session = journal.startSession("en", 100);
            var otherSession = journal.startSession("en", 100);
            var germanSession = journal.startSession("de", 100);
            assertThrows(IllegalArgumentException.class,
                    () -> journal.prepareQuestion(germanSession, saved, dictionary, CHOICE, FOREIGN_TO_RU, "cat", "кот"));
            var question = journal.prepareQuestion(session, saved, dictionary, WRITTEN_TRANSLATION, RU_TO_FOREIGN, "Кот", "cat");
            answer = new StudyJournal.Answer(UUID.randomUUID(), session, question, " Cat ", 200, DAY);
            room.library().edit(saved, "dog", "Edited after question preparation");
            assertEquals(MasteryState.EMPTY, journal.mastery(saved));
            assertThrows(IllegalArgumentException.class, () -> journal.recordAnswer(new StudyJournal.Answer(
                    UUID.randomUUID(), otherSession, question, "cat", 200, DAY)));
            assertThrows(IllegalArgumentException.class, () -> journal.recordAnswer(new StudyJournal.Answer(
                    UUID.randomUUID(), session, question, "cat", 99, DAY)));
            assertEquals(new StudyJournal.Result(true, true), journal.recordAnswer(answer));
            assertEquals(new StudyJournal.Result(false, true), journal.recordAnswer(answer));
            assertThrows(IllegalArgumentException.class, () -> journal.recordAnswer(new StudyJournal.Answer(
                    answer.attemptId(), session, question, "dog", 200, DAY)));
            assertThrows(IllegalArgumentException.class, () -> journal.recordAnswer(new StudyJournal.Answer(
                    UUID.randomUUID(), session, question, "cat", 200, DAY)));
            assertEquals(2, journal.mastery(saved).score());

            var wrong = journal.prepareQuestion(session, saved, dictionary, CHOICE, FOREIGN_TO_RU, "cat", "ёж");
            assertEquals(new StudyJournal.Result(true, false), journal.recordAnswer(
                    new StudyJournal.Answer(UUID.randomUUID(), session, wrong, "Еж", 201, DAY)));
            assertEquals(1, journal.mastery(saved).score());
            room.library().remove(saved);
            assertNull(journal.storedMastery(saved));
            assertNull(journal.storedScope(saved));
        } finally {
            room.close();
        }
        var reopened = PersonalDatabase.builder(context, name).build();
        try {
            var journal = reopened.study();
            var snapshot = journal.question(answer.sessionId().toString(), answer.questionId().toString());
            assertNull(snapshot.savedId);
            assertEquals("stable-en", snapshot.entryId);
            assertEquals("sense-en", snapshot.senseId);
            assertEquals("en", snapshot.targetLang);
            assertEquals("cat", snapshot.foreignLemma);
            assertEquals("Кот", snapshot.prompt);
            assertEquals(DAY.toString(), journal.attempt(answer.attemptId().toString()).localDay);
            assertEquals(new StudyJournal.Result(false, true), journal.recordAnswer(answer));
            assertEquals(2, count(reopened.getOpenHelper().getWritableDatabase(), "study_attempts"));
        } finally {
            reopened.close();
        }
    }

    @Test public void rollsBackAttemptWhenMasteryWriteFails() {
        var room = PersonalDatabase.builder(context, name).build();
        try {
            var journal = room.study();
            var db = room.getOpenHelper().getWritableDatabase();
            long saved = saveResolved(room);
            var session = journal.startSession("en", 100);
            var question = journal.prepareQuestion(session, saved, new LocalDictionaryRepository(context),
                    CHOICE, FOREIGN_TO_RU, "cat", "кот");
            var answer = new StudyJournal.Answer(UUID.randomUUID(), session, question, "ко́т", 101, DAY);
            db.execSQL("CREATE TRIGGER fail_mastery BEFORE INSERT ON mastery BEGIN SELECT RAISE(ABORT,'test failure'); END");
            assertThrows(SQLiteException.class, () -> journal.recordAnswer(answer));
            assertNull(journal.attempt(answer.attemptId().toString()));
            assertNull(journal.storedMastery(saved));
            db.execSQL("DROP TRIGGER fail_mastery");
            assertEquals(new StudyJournal.Result(true, true), journal.recordAnswer(answer));
            assertEquals(1, journal.mastery(saved).score());
        } finally {
            room.close();
        }
    }

    private static long saveResolved(PersonalDatabase room) {
        var saved = new PersonalDatabase.Saved();
        saved.entryId = "stable-en";
        saved.senseId = "sense-en";
        long id = room.library().save(saved);
        room.study().setScope(id, "en", "stable-en", "cat");
        return id;
    }

    private SQLiteOpenHelper legacyDatabase(int version) throws Exception {
        var assets = InstrumentationRegistry.getInstrumentation().getContext().getAssets();
        try (var input = new BufferedReader(new InputStreamReader(
                assets.open("app.lexiflow.data.PersonalDatabase/" + version + ".json"), StandardCharsets.UTF_8))) {
            var json = new StringBuilder();
            String line;
            while ((line = input.readLine()) != null) json.append(line);
            var schema = new JSONObject(json.toString()).getJSONObject("database");
            return new SQLiteOpenHelper(context, name, null, schema.getInt("version")) {
                @Override public void onConfigure(SQLiteDatabase db) {
                    db.setForeignKeyConstraintsEnabled(true);
                }

                @Override public void onCreate(SQLiteDatabase db) {
                    try {
                        var entities = schema.getJSONArray("entities");
                        for (int i = 0; i < entities.length(); i++) {
                            var entity = entities.getJSONObject(i);
                            String table = entity.getString("tableName");
                            db.execSQL(entity.getString("createSql").replace("${TABLE_NAME}", table));
                            var indices = entity.getJSONArray("indices");
                            for (int j = 0; j < indices.length(); j++) {
                                db.execSQL(indices.getJSONObject(j).getString("createSql").replace("${TABLE_NAME}", table));
                            }
                        }
                        var setup = schema.getJSONArray("setupQueries");
                        for (int i = 0; i < setup.length(); i++) db.execSQL(setup.getString(i));
                    } catch (org.json.JSONException malformedSchema) {
                        throw new AssertionError(malformedSchema);
                    }
                }

                @Override public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
                    throw new AssertionError("Fixture unexpectedly upgraded outside Room");
                }
            };
        }
    }

    private static void assertNoForeignKeyErrors(SupportSQLiteDatabase db) {
        try (var cursor = db.query("PRAGMA foreign_key_check")) {
            assertFalse(cursor.moveToFirst());
        }
    }

    private static int count(SupportSQLiteDatabase db, String table) {
        try (var cursor = db.query("SELECT count(*) FROM " + table)) {
            assertTrue(cursor.moveToFirst());
            return cursor.getInt(0);
        }
    }
}
