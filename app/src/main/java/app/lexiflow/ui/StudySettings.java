package app.lexiflow.ui;

import app.lexiflow.data.MasteryState.Kind;

record StudySettings(boolean premium, int limit, int categories) {
    static final int ALL = (1 << Category.values().length) - 1;
    static final int BASE_TYPES = Category.CHOICE.bit() | Category.LETTERS.bit();
    static final StudySettings FREE = new StudySettings(false, 20, ALL);

    static StudySettings restorePremium(int limit,int categories,boolean direct) {
        int restoredLimit = limit == 10 || limit == 30 ? limit : 20;
        int restoredCategories = categories & ALL;
        if (restoredCategories == 0) restoredCategories = ALL;
        if (direct && (restoredCategories & BASE_TYPES) == 0) restoredCategories = BASE_TYPES;
        return new StudySettings(true,restoredLimit,restoredCategories);
    }

    enum Category {
        CHOICE, WRITTEN, LETTERS, CONTEXT;

        int bit() {
            return 1 << ordinal();
        }
    }

    StudySettings {
        if (!premium) {
            limit = 20;
            categories = ALL;
        }
        if ((limit != 10 && limit != 20 && limit != 30) || categories == 0 || (categories & ~ALL) != 0) {
            throw new IllegalArgumentException("Invalid study settings");
        }
    }

    boolean includes(Kind kind) {
        Category category = switch (kind) {
            case CHOICE -> Category.CHOICE;
            case WRITTEN_TRANSLATION -> Category.WRITTEN;
            case MISSING_LETTERS -> Category.LETTERS;
            case CONTEXT_CHOICE, CONTEXT_INPUT -> Category.CONTEXT;
        };
        return (categories & category.bit()) != 0;
    }
}
