"""Version 5 multilingual metadata, with the v4 lexical tables preserved."""
from release_package import METADATA_CHECK, METADATA_COLUMNS

CONTRACT = 'native-v1'
LANGUAGES = "'en','ru','de','es','fr','it','und'"
FOREIGN = "'de','es','fr','it'"


def upgrade(db):
    if db.execute('PRAGMA user_version').fetchone()[0] != 4:
        raise ValueError('Editorial metadata requires a v4 input')
    columns = METADATA_COLUMNS.replace("'en','ru','und'", LANGUAGES)
    rules = METADATA_CHECK.replace("'style','region','cefr'", "'style','region','cefr','usage'")
    db.executescript(f"""
        ALTER TABLE lexical_metadata RENAME TO lexical_metadata_old;
        CREATE TABLE lexical_metadata({columns} attribution_id TEXT NOT NULL, {rules});
        INSERT INTO lexical_metadata SELECT * FROM lexical_metadata_old ORDER BY id;
        DROP TABLE lexical_metadata_old;
        CREATE INDEX metadata_entry ON lexical_metadata(entry_id);
        CREATE INDEX metadata_sense ON lexical_metadata(sense_id);
        CREATE INDEX metadata_form ON lexical_metadata(form_id);
        PRAGMA user_version=5;
    """)


def verify_languages(db):
    mismatch = f"""
        SELECT 1 FROM lexical_metadata m
        LEFT JOIN sense s ON m.sense_id=s.id
        LEFT JOIN form f ON m.form_id=f.id
        LEFT JOIN entry e ON e.id=COALESCE(m.entry_id,s.entry_id,f.entry_id)
        WHERE e.id IS NULL
          OR (m.lang IN ({FOREIGN}) AND m.lang<>e.language)
          OR (e.language IN ({FOREIGN}) AND m.kind IN ('definition','usage') AND m.lang<>e.language)
          OR (m.kind='usage' AND m.lang<>e.language)
        LIMIT 1
    """
    if db.execute(mismatch).fetchone():
        raise ValueError('Metadata language differs from its lexical owner')
