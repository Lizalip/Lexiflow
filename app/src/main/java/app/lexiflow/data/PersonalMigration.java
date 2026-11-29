package app.lexiflow.data;

import androidx.annotation.NonNull;
import androidx.room.migration.Migration;
import androidx.sqlite.db.SupportSQLiteDatabase;

final class PersonalMigration {
    private PersonalMigration() {}

    static final Migration V1_TO_V2 = new Migration(1, 2) {
        @Override
        public void migrate(@NonNull SupportSQLiteDatabase db) {
            db.execSQL("CREATE TABLE saved_scope (savedId INTEGER NOT NULL PRIMARY KEY, "
                    + "targetLang TEXT NOT NULL, sourceLang TEXT, foreignEntryId TEXT, foreignLemma TEXT, "
                    + "FOREIGN KEY(savedId) REFERENCES saved(id) ON DELETE CASCADE)");
            db.execSQL("INSERT INTO saved_scope (savedId,targetLang) SELECT id,'en' FROM saved");
            db.execSQL("CREATE TABLE mastery (savedId INTEGER NOT NULL PRIMARY KEY, score INTEGER NOT NULL, "
                    + "auto INTEGER NOT NULL, manual INTEGER NOT NULL, warning INTEGER NOT NULL, recovery INTEGER NOT NULL, "
                    + "FOREIGN KEY(savedId) REFERENCES saved_scope(savedId) ON DELETE CASCADE)");
            db.execSQL("CREATE TABLE study_sessions (id TEXT NOT NULL PRIMARY KEY, "
                    + "targetLang TEXT NOT NULL, startedAt INTEGER NOT NULL)");
            db.execSQL("CREATE TABLE study_questions (sessionId TEXT NOT NULL, questionId TEXT NOT NULL, "
                    + "savedId INTEGER, entryId TEXT NOT NULL, senseId TEXT NOT NULL, targetLang TEXT NOT NULL, "
                    + "foreignLemma TEXT NOT NULL, kind TEXT NOT NULL, direction TEXT NOT NULL, "
                    + "prompt TEXT NOT NULL, answerKey TEXT NOT NULL, PRIMARY KEY(sessionId,questionId), "
                    + "FOREIGN KEY(sessionId) REFERENCES study_sessions(id), "
                    + "FOREIGN KEY(savedId) REFERENCES saved(id) ON DELETE SET NULL)");
            db.execSQL("CREATE INDEX index_study_questions_savedId ON study_questions(savedId)");
            db.execSQL("CREATE TABLE study_attempts (id TEXT NOT NULL PRIMARY KEY, sessionId TEXT NOT NULL, "
                    + "questionId TEXT NOT NULL, submitted TEXT NOT NULL, correct INTEGER NOT NULL, "
                    + "answeredAt INTEGER NOT NULL, localDay TEXT NOT NULL, "
                    + "FOREIGN KEY(sessionId,questionId) REFERENCES study_questions(sessionId,questionId))");
            db.execSQL("CREATE UNIQUE INDEX index_study_attempts_sessionId_questionId "
                    + "ON study_attempts(sessionId,questionId)");
        }
    };

    static final Migration V2_TO_V3 = new Migration(2, 3) {
        @Override
        public void migrate(@NonNull SupportSQLiteDatabase db) {
            db.execSQL("ALTER TABLE collections ADD COLUMN targetLang TEXT NOT NULL DEFAULT 'en'");
            db.execSQL("DROP INDEX index_collections_name");
            db.execSQL("CREATE UNIQUE INDEX index_collections_targetLang_name ON collections(targetLang,name)");
            db.execSQL("ALTER TABLE study_sessions ADD COLUMN closedAt INTEGER");
            db.execSQL("ALTER TABLE study_sessions ADD COLUMN closeReason TEXT");
            db.execSQL("ALTER TABLE study_questions ADD COLUMN cardId INTEGER");
            db.execSQL("ALTER TABLE study_questions ADD COLUMN expectedDue INTEGER");
            db.execSQL("ALTER TABLE study_questions ADD COLUMN intervalDays INTEGER");
            db.execSQL("ALTER TABLE study_questions ADD COLUMN exactChoice INTEGER NOT NULL DEFAULT 0");
            db.execSQL("ALTER TABLE study_questions ADD COLUMN tracksMastery INTEGER NOT NULL DEFAULT 1");
            db.execSQL("CREATE INDEX index_study_attempts_localDay ON study_attempts(localDay)");
            db.execSQL("CREATE TABLE known_events (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, "
                    + "targetLang TEXT NOT NULL, entryId TEXT NOT NULL, senseId TEXT NOT NULL, foreignLemma TEXT, "
                    + "known INTEGER NOT NULL, manual INTEGER NOT NULL, changedAt INTEGER NOT NULL)");
        }
    };
}
