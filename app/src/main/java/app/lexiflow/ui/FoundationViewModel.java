package app.lexiflow.ui;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.SavedStateHandle;
import androidx.lifecycle.ViewModel;
import app.lexiflow.data.DictionaryRepository;
import app.lexiflow.data.AppEdition;
import app.lexiflow.data.LocalDictionaryRepository;
import app.lexiflow.data.MasteryState;
import app.lexiflow.data.PersonalDatabase;
import app.lexiflow.data.StudyJournal;
import app.lexiflow.data.StudyLanguages;
import app.lexiflow.R;
import java.util.List;
import java.util.Map;
import java.util.Collections;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import java.util.function.BiFunction;

public final class FoundationViewModel extends ViewModel {
    private final SavedStateHandle state;
    record DictionaryView(DictionaryRepository.Status status, boolean synthetic,
                          List<DictionaryRepository.Hit> hits, DictionaryRepository.Entry entry, String corpusVersion,
                          boolean added, MasteryState mastery, Map<DictionaryRepository.Hit,MasteryState> hitMastery,
                          PersonalDatabase.Saved personalEntry) {
        DictionaryView(DictionaryRepository.Status status,boolean synthetic,List<DictionaryRepository.Hit> hits,
                       DictionaryRepository.Entry entry,String corpusVersion,boolean added,MasteryState mastery,
                       Map<DictionaryRepository.Hit,MasteryState> hitMastery) {
            this(status,synthetic,hits,entry,corpusVersion,added,mastery,hitMastery,null);
        }
        DictionaryView(DictionaryRepository.Status status,boolean synthetic,List<DictionaryRepository.Hit> hits,
                       DictionaryRepository.Entry entry,String corpusVersion) {
            this(status,synthetic,hits,entry,corpusVersion,false,null,Collections.emptyMap());
        }
        boolean manualKnown() { return mastery != null && mastery.manual(); }
    }
    private LocalDictionaryRepository dictionary;
    private PersonalDatabase personal;
    private android.content.SharedPreferences preferences;
    private android.content.res.AssetManager assets;
    private Handler main;
    private ExecutorService worker;
    private Runnable scheduled;
    private Runnable scheduledPersonalSearch;
    private volatile int request;
    private volatile boolean disposed;
    final MutableLiveData<DictionaryView> dictionaryView = new MutableLiveData<>();
    final MutableLiveData<List<PersonalDatabase.Collection>> homeCollections = new MutableLiveData<>();
    final MutableLiveData<LearningRanks.Summary> homeRanks = new MutableLiveData<>();
    final MutableLiveData<List<CuratedCollections.Collection>> curatedCollections = new MutableLiveData<>();
    final MutableLiveData<LocalDictionaryRepository.ActivationStage> activation = new MutableLiveData<>();
    static final int PERSONAL_PAGE_SIZE = 50;
    static final int STUDY_ALL = 0, STUDY_NEW = 1, STUDY_DUE = 2;
    record PersonalView(Screen screen,long collection,int page,int rowCount,int savedCount,
                        boolean notesOnly,String savedQuery,boolean alphabetical,
                        List<PersonalDatabase.Saved> saved, Map<String,String> sourceLanguages, List<PersonalDatabase.Collection> collections,
                        PersonalDatabase.LearningCounts learning,LearningStatistics statistics,Map<Long,MasteryState> mastery,
                        List<PersonalDatabase.Saved> collectionCandidates,Map<Long,Integer> collectionCounts) {}
    final MutableLiveData<PersonalView> personalView = new MutableLiveData<>();
    final MutableLiveData<Boolean> personalError = new MutableLiveData<>();
    final MutableLiveData<Integer> notice = new MutableLiveData<>();
    final MutableLiveData<Boolean> studyNavigation = new MutableLiveData<>();
    final MutableLiveData<Boolean> quizUpdated = new MutableLiveData<>();
    final MutableLiveData<List<GuestApi.Assignment>> demoAssignments = new MutableLiveData<>(List.of());
    record AssignmentPreview(String title,List<CuratedCollections.Word> words) {}
    final MutableLiveData<AssignmentPreview> assignmentPreview = new MutableLiveData<>();
    private boolean grading;
    private boolean preparingStudy;
    private boolean recordingAnswer;
    private boolean markingStudyKnown;
    private boolean studyDemo;
    private AppEdition edition = AppEdition.STANDARD;
    private GuestAccount guestAccount;
    private boolean startingStudy;
    private boolean copyingCurated;
    private volatile int preparationGeneration;
    private Screen preparationOrigin;
    private QuizSession preparedQuiz;
    private StudySettings preparationSettings;
    private int preparationTypes = StudySettings.BASE_TYPES;
    private String preparationLanguage = StudyLanguages.DEFAULT;
    private String studyLanguage = StudyLanguages.DEFAULT;
    private BiFunction<PersonalDatabase.Library,Long,List<PersonalDatabase.Exercise>> preparationLookup;
    private DictionaryView answerArticle;
    private String answerDraft = "";
    private record PersistedAnswer(StudyJournal.Result result, boolean newlyKnown, QuizSession.Subject subject) {}

    public FoundationViewModel(SavedStateHandle state) {
        this.state = state;
    }

    boolean hasDictionary() {
        return dictionary != null && dictionary.status() == DictionaryRepository.Status.AVAILABLE;
    }

    void connect(Context context) {
        if (worker != null) return;
        dictionary = LocalDictionaryRepository.observingActivation(context,stage -> main.post(() -> {
            if (disposed) return;
            if (stage == LocalDictionaryRepository.ActivationStage.PREVIOUS_RETAINED) {
                notice.setValue(R.string.dictionary_previous_retained);
            } else {
                activation.setValue(stage);
            }
        }));
        personal = PersonalDatabase.open(context);
        preferences = context.getApplicationContext().getSharedPreferences("lexiflow-learning",Context.MODE_PRIVATE);
        String persistedLanguage = preferences.getString("studyLanguage",StudyLanguages.DEFAULT);
        if (StudyLanguages.SUPPORTED.contains(persistedLanguage)) studyLanguage = persistedLanguage;
        assets = context.getApplicationContext().getAssets();
        edition = LocalDictionaryRepository.edition(context);
        studyDemo = edition.mockEntitlements();
        main = new Handler(Looper.getMainLooper());
        worker = Executors.newSingleThreadExecutor();
        if (edition == AppEdition.GUEST) {
            guestAccount = new GuestAccount(context.getApplicationContext(),main,
                    assignment -> assignmentWords(assignment) != null);
            guestAccount.refresh();
        }
        var restored = quiz();
        if (restored != null && restored.studyId() != null && !restored.saved()) {
            state.remove("quiz");
            if (screen() == Screen.STUDY) state.set("screen", Screen.REVIEW.name());
        }
        if (screen() == Screen.STUDY_PREP || screen() == Screen.FLASHCARDS) state.set("screen", Screen.REVIEW.name());
        boolean verifyPersistedLanguage = screen()!=Screen.SEARCH || !StudyLanguages.DEFAULT.equals(persistedLanguage);
        worker.execute(() -> {
            try {
                personal.recoverStudySessions(System.currentTimeMillis());
                if (verifyPersistedLanguage) {
                    dictionary.load();
                    var available = dictionary.installedLanguages();
                    main.post(() -> {
                        if (!disposed && !available.isEmpty() && !available.contains(studyLanguage)) {
                            useLanguage(StudyLanguages.availableOrFirst(studyLanguage,available));
                        }
                    });
                }
            } catch (RuntimeException failure) {
                android.util.Log.w("LexiFlowStudy", "Could not recover study sessions", failure);
                notifyResult(R.string.personal_error);
            }
        });
        if (screen() == Screen.SEARCH || screen() == Screen.PROGRESS) refreshHomeCollections();
    }

    void refresh(boolean debounce) {
        if (worker == null) return;
        if (scheduled != null) main.removeCallbacks(scheduled);
        final int current = ++request;
        final String text = query();
        final String entryId = state.get("entryId");
        final String senseId = selectedSense();
        final boolean reverse = reverse();
        final String language = studyLanguage;
        final Screen screen = screen();
        if (screen == Screen.STUDY) {
            finishQuiz();
            return;
        }
        if (screen == Screen.STUDY_PREP) return;
        if (screen == Screen.GUIDES) return;
        if (screen == Screen.CURATED || screen == Screen.COLLECTIONS) refreshCuratedCollections();
        if (screen == Screen.CURATED) return;
        if (screen != Screen.SEARCH && screen != Screen.ENTRY && screen != Screen.SETTINGS) {
            refreshPersonal();
            return;
        }
        boolean showSearchMastery = masteryMode() == MasteryDisplay.Mode.ALL;
        var previous = dictionaryView.getValue();
        dictionaryView.setValue(new DictionaryView(DictionaryRepository.Status.LOADING,false,Collections.emptyList(),null,
                previous == null ? null : previous.corpusVersion()));
        scheduled = () -> worker.execute(() -> {
            if (current != request) return;
            DictionaryView result;
            try {
                dictionary.load();
                if (screen == Screen.SEARCH && text.trim().isEmpty()) refreshCuratedCollections();
                List<DictionaryRepository.Hit> hits = screen == Screen.SEARCH
                        ? dictionary.search(text,reverse,language) : Collections.emptyList();
                DictionaryRepository.Entry entry = screen == Screen.ENTRY && entryId != null ? dictionary.entry(entryId) : null;
                var sense = entry == null ? null : ArticleDisplay.selectedSense(entry,senseId);
                boolean added = entry != null && isAdded(personal.library(),entry,sense);
                var hitMastery = new java.util.HashMap<DictionaryRepository.Hit,MasteryState>();
                if (showSearchMastery) for (var hit : hits) {
                    if (hit.senseId() == null || hit.senseId().isEmpty()) continue;
                    var mastery = savedMastery(hit.entryId(),hit.senseId());
                    hitMastery.put(hit,mastery == null ? MasteryState.EMPTY : mastery);
                }
                result = new DictionaryView(dictionary.status(),dictionary.isSynthetic(),hits,entry,
                        dictionary.corpusVersion(),added,sense == null ? null : savedMastery(entry.id(),sense.id()),
                        hitMastery,added ? personal.library().exactSaved(entry.id(),sense == null ? "" : sense.id()) : null);
            } catch (RuntimeException failure) {
                result = new DictionaryView(DictionaryRepository.Status.ERROR,false,Collections.emptyList(),null,null);
            }
            DictionaryView completed = result;
            main.post(() -> {
                if (current != request) return;
                if (completed.status() == DictionaryRepository.Status.AVAILABLE
                        && !dictionary.installedLanguages().contains(language)) {
                    useLanguage(StudyLanguages.availableOrFirst(language,dictionary.installedLanguages()));
                } else dictionaryView.setValue(completed);
            });
        });
        main.postDelayed(scheduled, debounce ? 250 : 0);
    }

    String studyLanguage() { return studyLanguage; }

    boolean selectLanguage(String language) {
        if (!availableStatisticsLanguages().contains(language)) return false;
        if (language.equals(studyLanguage)) return true;
        if ((quiz() != null && !quiz().saved()) || startingStudy || grading || recordingAnswer) {
            notice.setValue(R.string.language_finish_study);
            return false;
        }
        state.remove("quiz");
        useLanguage(language);
        return true;
    }

    private void useLanguage(String language) {
        studyLanguage = language;
        preferences.edit().putString("studyLanguage",language).apply();
        setCollection(0);
        personalView.setValue(null);
        homeCollections.setValue(null);
        show(screen() == Screen.SETTINGS ? Screen.SETTINGS : Screen.SEARCH);
    }

    private String searchKey(String key) { return StudyLanguages.DEFAULT.equals(studyLanguage) ? key : key+"."+studyLanguage; }

    boolean reverse() { return Boolean.TRUE.equals(state.get(searchKey("reverse"))); }
    MasteryDisplay.Mode masteryMode() {
        if (preferences == null) return MasteryDisplay.Mode.PERSONAL;
        return MasteryDisplay.Mode.valueOf(preferences.getString("masteryDisplay",MasteryDisplay.Mode.PERSONAL.name()));
    }

    void setMasteryMode(MasteryDisplay.Mode mode) {
        preferences.edit().putString("masteryDisplay",mode.name()).apply();
        refresh(false);
    }

    private MasteryState savedMastery(String entryId,String senseId) {
        long saved = personal.library().savedId(entryId,senseId);
        return saved == 0 ? null : personal.study().mastery(saved);
    }
    void toggleDirection() { state.set(searchKey("reverse"), !reverse()); setSearchScroll(0); refresh(false); }
    int searchScroll() { Integer scroll = state.get(searchKey("searchScroll")); return scroll == null ? 0 : scroll; }
    void setSearchScroll(int scroll) { state.set(searchKey("searchScroll"),scroll); }
    String selectedSense() { return state.get("senseId"); }
    void select(String entryId, String senseId) {
        state.set("entryId",entryId);
        state.set("senseId",senseId);
        open(Screen.ENTRY);
    }

    void refreshPersonal() { changePersonal(library -> {}); }

    void changePersonal(Consumer<PersonalDatabase.Library> change) {
        if (worker == null) return;
        Screen target = screen();
        long collection = collection();
        int requestedPage = personalPage(target);
        boolean notesOnly = target == Screen.VOCABULARY && notesOnly();
        int masteryFilter = target == Screen.VOCABULARY ? savedMasteryFilter() : 0;
        boolean alphabetical = target == Screen.VOCABULARY && alphabetical();
        boolean showMastery = masteryMode().shows(true);
        String language = studyLanguage;
        String statisticsLanguage = statisticsLanguage();
        String savedQuery = target == Screen.VOCABULARY ? savedQuery() : "";
        worker.execute(() -> {
            try {
                PersonalDatabase.Library library = personal.library();
                change.accept(library);
                long now = System.currentTimeMillis();
                int savedCount = target == Screen.VOCABULARY || target == Screen.PROGRESS || target == Screen.REVIEW
                        ? library.scopedSavedCount(language,false,null) : 0;
                String pattern = savedPattern(savedQuery);
                boolean filtered = notesOnly || pattern != null || masteryFilter != 0;
                int rowCount = target == Screen.VOCABULARY
                        ? (filtered ? library.scopedSavedCount(language,notesOnly,pattern,masteryFilter) : savedCount)
                        : target == Screen.COLLECTIONS && collection != 0 ? library.collectionSize(collection) : 0;
                int page = Math.min(requestedPage, Math.max(0,(rowCount-1)/PERSONAL_PAGE_SIZE));
                int offset = page * PERSONAL_PAGE_SIZE;
                List<PersonalDatabase.Saved> saved = target == Screen.VOCABULARY
                        ? library.scopedSavedPage(language,notesOnly,pattern,masteryFilter,alphabetical,PERSONAL_PAGE_SIZE,offset)
                        : target == Screen.COLLECTIONS && collection != 0
                        ? library.collectionPage(collection,PERSONAL_PAGE_SIZE,offset) : Collections.emptyList();
                var entryIds = saved.stream().map(row -> row.entryId).collect(java.util.stream.Collectors.toSet());
                var mastery = new java.util.HashMap<Long,MasteryState>();
                if (showMastery) for (var row : saved) {
                    if (!row.senseId.isEmpty()) mastery.put(row.id,personal.study().mastery(row.id));
                }
                var snapshot = new PersonalView(target,collection,page,rowCount,savedCount,notesOnly,savedQuery,alphabetical,saved,
                        dictionary.sourceLanguages(entryIds),
                        target == Screen.VOCABULARY || target == Screen.COLLECTIONS || target == Screen.PROGRESS || target == Screen.REVIEW
                                || target == Screen.TEACHER
                                ? library.collections(language) : Collections.emptyList(),
                        target == Screen.REVIEW ? library.learningCounts(now,language) : null,
                        target == Screen.PROGRESS || target == Screen.PROFILE
                                ? statistics(now,target == Screen.PROGRESS ? statisticsLanguage : null) : null,mastery,
                        target == Screen.COLLECTIONS && collection != 0
                                ? library.recentOutsideCollection(collection,PERSONAL_PAGE_SIZE) : Collections.emptyList(),
                        target == Screen.COLLECTIONS && collection == 0 ? collectionCounts(library) : Collections.emptyMap());
                main.post(() -> {
                    if (disposed || target != screen() || collection != collection() || !language.equals(studyLanguage)
                            || requestedPage != personalPage(target)
                            || (target == Screen.PROGRESS
                            && !java.util.Objects.equals(statisticsLanguage,statisticsLanguage()))
                            || (target == Screen.VOCABULARY
                            && (notesOnly != notesOnly() || alphabetical != alphabetical()
                            || masteryFilter != savedMasteryFilter() || !savedQuery.equals(savedQuery())))) return;
                    state.set(pageKey(target),page);
                    personalError.setValue(false);
                    personalView.setValue(snapshot);
                });
            } catch (RuntimeException failure) {
                main.post(() -> { if (!disposed) personalError.setValue(true); });
            }
        });
    }

    private static Map<Long,Integer> collectionCounts(PersonalDatabase.Library library) {
        var counts = new java.util.HashMap<Long,Integer>();
        for (var row : library.collectionCounts()) counts.put(row.collectionId,row.words);
        return counts;
    }

    java.util.Set<String> availableStatisticsLanguages() {
        return dictionary == null ? Collections.emptySet() : dictionary.installedLanguages();
    }

    String statisticsLanguage() { return state.get("statisticsLanguage"); }

    void filterStatistics(String language) {
        if (language != null && !availableStatisticsLanguages().contains(language)) return;
        state.set("statisticsLanguage",language);
        refreshPersonal();
    }

    private LearningStatistics statistics(long now,String language) {
        var today = Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault()).toLocalDate();
        return personal.runInTransaction(() -> {
            var journal = personal.study();
            return LearningStatistics.summarize(journal.knownLemmaCount(language),journal.learningLemmaCount(language),
                    journal.activityDays("0001-01-01","9999-12-31",language),today);
        });
    }

    private static boolean isAdded(PersonalDatabase.Library library,DictionaryRepository.Entry entry,
                                   DictionaryRepository.Sense sense) {
        long id = library.savedId(entry.id(),sense == null ? "" : sense.id());
        return id > 0;
    }

    void addWord(DictionaryView view,DictionaryRepository.Sense sense) {
        if (worker == null || view.added() || view != dictionaryView.getValue() || screen() != Screen.ENTRY) return;
        var entry = view.entry();
        var item = savedItem(entry,sense);
        boolean hasAnswer = !ArticleDisplay.translations(sense,false).isEmpty();
        String language = studyLanguage;
        worker.execute(() -> {
            try {
                var library = personal.library();
                if (!isAdded(library,entry,sense)) {
                    if (hasAnswer) library.learn(item,System.currentTimeMillis(),language);
                    else library.save(item,language);
                }
                var mastery = sense == null ? null : savedMastery(entry.id(),sense.id());
                var savedEntry = library.exactSaved(entry.id(),sense == null ? "" : sense.id());
                main.post(() -> {
                    if (disposed || screen() != Screen.ENTRY || view != dictionaryView.getValue()) return;
                    dictionaryView.setValue(new DictionaryView(view.status(),view.synthetic(),view.hits(),
                            entry,view.corpusVersion(),true,mastery,Collections.emptyMap(),savedEntry));
                    notice.setValue(hasAnswer ? R.string.word_added_for_study : R.string.saved_notice);
                });
            } catch (RuntimeException failure) {
                notifyResult(R.string.personal_error);
            }
        });
    }

    void toggleManualKnown(DictionaryView view, DictionaryRepository.Sense sense) {
        if (worker == null || sense == null || view != dictionaryView.getValue() || screen() != Screen.ENTRY) return;
        String language = studyLanguage;
        worker.execute(() -> {
            try {
                boolean marked = !view.manualKnown();
                personal.setManualKnown(savedItem(view.entry(),sense), dictionary, language, marked, System.currentTimeMillis());
                long savedId = personal.library().savedId(view.entry().id(),sense.id());
                var mastery = personal.study().mastery(savedId);
                var savedEntry = personal.library().exactSaved(view.entry().id(),sense.id());
                main.post(() -> {
                    if (disposed) return;
                    if (marked) excludeUnanswered(savedId);
                    if (screen() == Screen.ENTRY && view == dictionaryView.getValue()) {
                        dictionaryView.setValue(new DictionaryView(view.status(),view.synthetic(),view.hits(),
                                view.entry(),view.corpusVersion(),savedId > 0,mastery,Collections.emptyMap(),savedEntry));
                    }
                });
            } catch (RuntimeException failure) {
                notifyResult(R.string.personal_error);
            }
        });
    }

    void learn(PersonalDatabase.Saved item) {
        if (item.answer.trim().isEmpty() && item.custom.trim().isEmpty()) return;
        String language = studyLanguage;
        prepareQuiz((library,now) -> {
            long id = library.learn(item,now,language);
            var exercise = library.quizExercise(id);
            return exercise == null ? Collections.emptyList() : Collections.singletonList(exercise);
        });
    }

    void startStudy(int mode,long collection) {
        String language = studyLanguage;
        prepareQuiz((library,now) -> {
            var queue = library.quizQueue(now,mode,collection,40,language);
            if (mode != STUDY_NEW || collection != 0) return queue;
            var newWords = new java.util.ArrayList<PersonalDatabase.Exercise>();
            for (var card : queue) if (!personal.study().mastery(card.savedId).auto()) newWords.add(card);
            return newWords;
        });
    }

    private void prepareQuiz(BiFunction<PersonalDatabase.Library,Long,List<PersonalDatabase.Exercise>> lookup) {
        if (worker == null || screen() == Screen.STUDY_PREP || startingStudy || grading) return;
        if (canResumeStudy() || (quiz()!=null && !quiz().saved())) { navigateStudy(Screen.STUDY); return; }
        preparationOrigin = screen();
        preparationLanguage = studyLanguage;
        preparationLookup = lookup;
        navigateStudy(Screen.STUDY_PREP);
        loadPreparation();
        quizUpdated.setValue(true);
    }

    private void loadPreparation() {
        var lookup = preparationLookup;
        var settings = studySettings();
        preparationSettings = settings;
        int generation = ++preparationGeneration;
        preparedQuiz = null;
        preparationFailed = false;
        preparationTypes = StudySettings.BASE_TYPES;
        preparingStudy = true;
        worker.execute(() -> {
            try {
                if (disposed || generation != preparationGeneration) return;
                dictionary.load();
                if (dictionary.status() != DictionaryRepository.Status.AVAILABLE) {
                    throw new IllegalStateException("Dictionary unavailable for study");
                }
                if (disposed || generation != preparationGeneration) return;
                var eligible = lookup.apply(personal.library(),System.currentTimeMillis());
                if (disposed || generation != preparationGeneration) return;
                var reviewed = ReviewedCueCatalog.load(assets,dictionary);
                int types = StudySettings.BASE_TYPES;
                for (var card : eligible) {
                    var cue = card.sourceAnswer ? reviewed.get(card.senseId) : null;
                    if (cue == null) continue;
                    if (cue.written()) types |= StudySettings.Category.WRITTEN.bit();
                    if (!cue.example().isEmpty()) types |= StudySettings.Category.CONTEXT.bit();
                }
                int availableTypes = types;
                var draft = QuizFactory.create(dictionary,eligible,settings,reviewed,new java.util.Random(),
                        () -> disposed || generation != preparationGeneration);
                main.post(() -> {
                    if (disposed || generation != preparationGeneration) return;
                    preparingStudy = false;
                    preparationTypes = availableTypes;
                    preparedQuiz = draft;
                    if (directStudy() && !draft.finished()) startPreparedStudy();
                    quizUpdated.setValue(true);
                });
            } catch (RuntimeException failure) {
                android.util.Log.w("LexiFlowStudy","Could not prepare study",failure);
                main.post(() -> {
                    if (disposed || generation != preparationGeneration) return;
                    preparingStudy = false;
                    preparationFailed = true;
                    personalError.setValue(true);
                    quizUpdated.setValue(true);
                });
            }
        });
    }

    QuizSession preparedQuiz() { return preparedQuiz; }
    private boolean preparationFailed;
    boolean preparationFailed() { return preparationFailed; }
    boolean directStudy() { return edition == AppEdition.DEMO || edition == AppEdition.GUEST; }
    void retryPreparation() {
        if (screen() != Screen.STUDY_PREP || preparingStudy()) return;
        if (preparedQuiz == null) loadPreparation();
        else startPreparedStudy();
        quizUpdated.setValue(true);
    }
    int preparationTypes() { return preparationTypes; }
    boolean preparingStudy() { return preparingStudy || startingStudy; }
    boolean studyDemo() { return studyDemo; }
    AppEdition edition() { return edition; }
    GuestAccount guestAccount() { return guestAccount; }

    boolean canOpenTeacher() {
        return demoTeacher() || (guestAccount != null && guestAccount.teacher());
    }

    boolean demoEditionChosen() { return preferences.getBoolean("demoEditionChosen",false); }

    boolean demoTeacher() {
        return edition == AppEdition.DEMO && studySettings().premium()
                && preferences.getBoolean("demoTeacher",false);
    }

    void chooseDemoEdition(boolean premium,boolean teacher) {
        if (edition != AppEdition.DEMO) return;
        preferences.edit().putBoolean("demoEditionChosen",true)
                .putBoolean("quizDemoPremium",premium).putBoolean("demoTeacher",premium && teacher).apply();
    }

    StudySettings studySettings() {
        if (!(studyDemo && preferences.getBoolean("quizDemoPremium",false))
                && !(guestAccount != null && guestAccount.premium())) return StudySettings.FREE;
        return StudySettings.restorePremium(preferences.getInt("quizLimit",20),
                preferences.getInt("quizCategories",StudySettings.ALL),directStudy());
    }

    void setStudySettings(StudySettings settings) {
        if ((screen() != Screen.STUDY_PREP && !(directStudy() && screen() == Screen.SETTINGS)) || startingStudy
                || !(studyDemo || guestAccount != null && guestAccount.premium())) return;
        var editor = preferences.edit();
        if (studyDemo) editor.putBoolean("quizDemoPremium",settings.premium());
        if (settings.premium()) editor.putInt("quizLimit",settings.limit()).putInt("quizCategories",settings.categories());
        editor.apply();
        if (screen() == Screen.STUDY_PREP) loadPreparation();
        quizUpdated.setValue(true);
    }

    void enableStudyPremium() {
        if (!studyDemo) return;
        setStudySettings(StudySettings.restorePremium(preferences.getInt("quizLimit",20),
                preferences.getInt("quizCategories",StudySettings.ALL),directStudy()));
    }

    void startPreparedStudy() {
        var draft = preparedQuiz;
        if (screen() != Screen.STUDY_PREP || draft == null || draft.finished() || preparingStudy()) return;
        if (!studySettings().equals(preparationSettings)) {
            loadPreparation();
            quizUpdated.setValue(true);
            return;
        }
        startingStudy = true;
        preparationFailed = false;
        String language = preparationLanguage;
        worker.execute(() -> {
            long startedAt = System.currentTimeMillis();
            try {
                draft.attachStudy(personal.study().startSession(language,startedAt));
                main.post(() -> {
                    startingStudy = false;
                    if (disposed) return;
                    if (screen() != Screen.STUDY_PREP || draft != preparedQuiz) {
                        worker.execute(() -> closeAbandonedDraft(draft));
                        return;
                    }
                    state.set("quiz",draft);
                    answerArticle = null;
                    answerDraft = "";
                    discardPreparation();
                    navigateStudy(Screen.STUDY);
                });
            } catch (RuntimeException failure) {
                main.post(() -> {
                    startingStudy = false;
                    if (!disposed) {
                        preparationFailed = true;
                        personalError.setValue(true);
                        quizUpdated.setValue(true);
                    }
                });
            }
        });
    }

    private void closeAbandonedDraft(QuizSession draft) {
        try {
            personal.closeStudy(draft.studyId(),StudyJournal.CloseReason.INTERRUPTED,System.currentTimeMillis());
        } catch (RuntimeException failure) {
            android.util.Log.w("LexiFlowStudy","Could not close abandoned study",failure);
        }
    }

    private void discardPreparation() {
        ++preparationGeneration;
        preparingStudy = false;
        preparedQuiz = null;
        preparationLookup = null;
    }

    private void navigateStudy(Screen target) {
        open(target);
        studyNavigation.setValue(true);
    }

    QuizSession quiz() { return state.get("quiz"); }
    boolean canResumeStudy() { var quiz = quiz(); return quiz != null && !quiz.finished(); }
    boolean grading() { return grading; }
    boolean recordingAnswer() { return recordingAnswer; }
    boolean markingStudyKnown() { return markingStudyKnown; }
    void answerQuiz(int choice) {
        var quiz = quiz();
        var question = quiz == null ? null : quiz.question();
        if (question == null || choice < 0 || choice >= question.options().size()) return;
        submitAnswer(quiz,question,choice,question.options().get(choice));
    }

    String answerDraft() { return answerDraft; }
    void setAnswerDraft(String text) { answerDraft = text; }

    void submitTypedAnswer() {
        var quiz = quiz();
        var question = quiz == null ? null : quiz.question();
        if (question == null || !question.options().isEmpty() || answerDraft.trim().isEmpty()) return;
        String text = directStudy() && question.kind() == MasteryState.Kind.MISSING_LETTERS
                ? MissingLetters.answer(question.prompt(),java.util.Arrays.asList(answerDraft.split("\t",-1))) : answerDraft;
        if (!text.isEmpty()) submitAnswer(quiz,question,-1,text);
    }

    private FlashcardDeck flashcards;
    private int flashcardGeneration;
    FlashcardDeck flashcards() { return flashcards; }

    void startFlashcards() {
        if (screen() != Screen.REVIEW || worker == null) return;
        String language = studyLanguage;
        int generation = ++flashcardGeneration;
        flashcards = null;
        navigateStudy(Screen.FLASHCARDS);
        worker.execute(() -> {
            try {
                dictionary.load();
                var cards = new java.util.ArrayList<FlashcardDeck.Card>();
                for (var item : personal.library().scopedSavedPage(language,false,null,false,30,0)) {
                    String translation = item.custom.isBlank() ? TranslationDisplay.answer(item.answer,true,
                            edition.researchDictionary()) : item.custom;
                    if (translation.isBlank()) continue;
                    var entry = dictionary.entry(item.entryId);
                    cards.add(new FlashcardDeck.Card(item.spelling,translation,entry == null ? null : entry.language()));
                }
                main.post(() -> {
                    if (disposed || generation != flashcardGeneration || screen() != Screen.FLASHCARDS
                            || !language.equals(studyLanguage)) return;
                    flashcards = new FlashcardDeck(cards);
                    quizUpdated.setValue(true);
                });
            } catch (RuntimeException failure) {
                main.post(() -> {
                    if (disposed || generation != flashcardGeneration || screen() != Screen.FLASHCARDS) return;
                    flashcards = new FlashcardDeck(List.of());
                    notice.setValue(R.string.personal_error);
                    quizUpdated.setValue(true);
                });
            }
        });
    }

    private void submitAnswer(QuizSession quiz,QuizSession.Question question,int choice,String text) {
        if (recordingAnswer || grading || quiz.hasAnswer()) return;
        if (quiz.studyId() == null) {
            if (quiz.answer(choice,new java.util.Random())) state.set("quiz",quiz);
            return;
        }
        long now = System.currentTimeMillis();
        var day = Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault()).toLocalDate();
        var answer = new StudyJournal.Answer(question.id(),quiz.studyId(),question.id(),text,now,day);
        var word = question.word();
        var card = new StudyJournal.CardSnapshot(word.card(),word.saved(),word.due(),word.days(),word.sourceAnswer());
        recordingAnswer = true;
        worker.execute(() -> {
            try {
                var persisted = personal.runInTransaction(() -> {
                    var journal = personal.study();
                    var scope = journal.resolveScope(word.saved(),dictionary);
                    boolean known = journal.lemmaKnown(word.saved());
                    var result = journal.recordExercise(answer,card,question.kind(),question.direction(),
                            question.snapshotPrompt(),question.correct(),dictionary);
                    var subject = scope == null || scope.foreignLemma == null ? null
                            : new QuizSession.Subject(scope.targetLang,scope.foreignLemma);
                    return new PersistedAnswer(result,result.recorded() && !known && journal.lemmaKnown(word.saved()),subject);
                });
                var article = loadAnswerArticle(word);
                main.post(() -> {
                    recordingAnswer = false;
                    if (disposed || quiz != quiz() || question != quiz.question()) return;
                    answerArticle = article;
                    if (quiz.applyAnswer(choice,text,persisted.result().correct(),persisted.newlyKnown(),
                            persisted.subject(),new java.util.Random())) {
                        state.set("quiz",quiz);
                    }
                    quizUpdated.setValue(true);
                });
            } catch (RuntimeException failure) {
                android.util.Log.w("LexiFlowStudy","Could not record answer",failure);
                main.post(() -> {
                    recordingAnswer = false;
                    if (disposed || quiz != quiz()) return;
                    notice.setValue(R.string.personal_error);
                    quizUpdated.setValue(true);
                });
            }
        });
    }

    private DictionaryView loadAnswerArticle(QuizSession.Word word) {
        try {
            var entry = dictionary.entry(word.entryId());
            var sense = entry == null ? null : ArticleDisplay.selectedSense(entry,word.senseId());
            return entry == null ? null : new DictionaryView(dictionary.status(),dictionary.isSynthetic(),
                    Collections.emptyList(),entry,dictionary.corpusVersion(),isAdded(personal.library(),entry,sense),
                    sense == null ? null : savedMastery(entry.id(),sense.id()),Collections.emptyMap(),
                    personal.library().exactSaved(entry.id(),sense == null ? "" : sense.id()));
        } catch (RuntimeException failure) {
            android.util.Log.w("LexiFlowStudy","Could not load answer article",failure);
            return null;
        }
    }

    DictionaryView answerArticle() { return answerArticle; }

    void toggleStudyKnown(DictionaryView article,DictionaryRepository.Sense sense) {
        var quiz = quiz();
        if (screen() != Screen.STUDY || quiz == null || !quiz.hasAnswer()
                || article != answerArticle || sense == null || markingStudyKnown) return;
        var question = quiz.question();
        String language = studyLanguage;
        markingStudyKnown = true;
        quizUpdated.setValue(true);
        worker.execute(() -> {
            try {
                boolean marked = !article.manualKnown();
                personal.setManualKnown(savedItem(article.entry(),sense),dictionary,language,marked,System.currentTimeMillis());
                long markedId = personal.library().savedId(article.entry().id(),sense.id());
                var mastery = personal.study().mastery(markedId);
                var savedEntry = personal.library().exactSaved(article.entry().id(),sense.id());
                main.post(() -> {
                    markingStudyKnown = false;
                    if (disposed || quiz != quiz()) return;
                    if (marked) {
                        excludeUnanswered(markedId);
                        if (markedId != question.word().saved()) excludeUnanswered(question.word().saved());
                    }
                    if (answerArticle != article) {
                        quizUpdated.setValue(true);
                        return;
                    }
                    answerArticle = new DictionaryView(article.status(),article.synthetic(),article.hits(),
                            article.entry(),article.corpusVersion(),true,mastery,Collections.emptyMap(),savedEntry);
                    quizUpdated.setValue(true);
                });
            } catch (RuntimeException failure) {
                main.post(() -> {
                    markingStudyKnown = false;
                    if (!disposed) {
                        notice.setValue(R.string.personal_error);
                        quizUpdated.setValue(true);
                    }
                });
            }
        });
    }

    void advanceQuiz() {
        var quiz = quiz();
        if (quiz == null || markingStudyKnown) return;
        if (quiz.advance()) {
            answerArticle = null;
            answerDraft = "";
            state.set("quiz",quiz);
        }
        finishQuiz();
    }

    private void finishQuiz() {
        var quiz = quiz();
        String language = studyLanguage;
        if (worker == null || quiz == null || !quiz.finished() || quiz.saved() || grading) return;
        Long startedAt = state.get("quizStartedAt");
        grading = true;
        worker.execute(() -> {
            try {
                long now = System.currentTimeMillis();
                if (quiz.studyId() == null) {
                    personal.library().gradeQuiz(quiz.grades(),now,startedAt == null ? now : startedAt);
                } else {
                    personal.closeStudy(quiz.studyId(),StudyJournal.CloseReason.COMPLETED,now);
                }
                Long next = personal.library().learningCounts(now,language).nextDue;
                main.post(() -> {
                    grading = false;
                    if (disposed || quiz != quiz()) return;
                    quiz.markSaved(next);
                    state.set("quiz",quiz);
                    refreshHomeCollections();
                    quizUpdated.setValue(true);
                });
            } catch (RuntimeException failure) {
                main.post(() -> {
                    grading = false;
                    if (!disposed) {
                        personalError.setValue(true);
                        quizUpdated.setValue(true);
                    }
                });
            }
        });
    }

    void interruptStudy() {
        var quiz = quiz();
        if (worker == null || quiz == null || quiz.studyId() == null || quiz.finished() || grading || recordingAnswer) return;
        grading = true;
        worker.execute(() -> {
            try {
                personal.closeStudy(quiz.studyId(),StudyJournal.CloseReason.INTERRUPTED,System.currentTimeMillis());
                main.post(() -> {
                    grading = false;
                    if (!disposed && quiz == quiz()) {
                        state.remove("quiz");
                        refresh(false);
                    }
                });
            } catch (RuntimeException failure) {
                main.post(() -> grading = false);
                notifyResult(R.string.personal_error);
            }
        });
    }

    private PersonalDatabase.Saved savedItem(DictionaryRepository.Entry entry,DictionaryRepository.Sense sense) {
        var item = new PersonalDatabase.Saved();
        item.entryId = entry.id();
        item.senseId = sense == null ? "" : sense.id();
        item.spelling = entry.spelling();
        item.answer = sense == null ? String.join(" · ",entry.senses().stream()
                .flatMap(value -> value.translations().stream()).distinct().collect(java.util.stream.Collectors.toList()))
                : String.join(" · ",sense.translations());
        return item;
    }

    void edit(long id,String translation,String note) {
        if (screen() == Screen.ENTRY || screen() == Screen.STUDY) {
            var question = screen() == Screen.STUDY && quiz() != null ? quiz().question() : null;
            worker.execute(() -> {
                try {
                    boolean edited = personal.library().edit(id,translation,note) == 1;
                    var article = edited && question != null ? loadAnswerArticle(question.word()) : null;
                    main.post(() -> {
                        if (disposed) return;
                        if (edited && screen() == Screen.ENTRY) refresh(false);
                        if (article != null && screen() == Screen.STUDY && quiz() != null
                                && quiz().question() == question) {
                            answerArticle = article;
                            quizUpdated.setValue(true);
                        }
                        notice.setValue(edited ? R.string.edited_notice : R.string.personal_error);
                    });
                } catch (RuntimeException failure) {
                    notifyResult(R.string.personal_error);
                }
            });
            return;
        }
        changePersonal(library -> {
            notifyResult(library.edit(id,translation,note) == 1 ? R.string.edited_notice : R.string.personal_error);
        });
    }

    void removeSaved(long id) {
        changePersonal(library -> {
            library.remove(id);
            main.post(() -> { if (!disposed) excludeUnanswered(id); });
        });
    }

    private void excludeUnanswered(long savedId) {
        var quiz = quiz();
        if (quiz != null && !quiz.finished()) {
            quiz.excludeUnanswered(savedId);
            state.set("quiz",quiz);
        }
    }

    void installBundledV2() {
        ++request;
        if (scheduled != null) main.removeCallbacks(scheduled);
        dictionaryView.setValue(new DictionaryView(DictionaryRepository.Status.LOADING,false,Collections.emptyList(),null,null));
        worker.execute(() -> {
            try {
                dictionary.installBundledV2();
                main.post(() -> {
                    if (!disposed) {
                        notice.setValue(R.string.dictionary_updated);
                        refresh(false);
                    }
                });
            } catch (Exception failure) {
                notifyResult(R.string.dictionary_update_rejected);
                main.post(() -> { if (!disposed) refresh(false); });
            }
        });
    }

    private void notifyResult(int message) {
        main.post(() -> { if (!disposed) notice.setValue(message); });
    }

    long collection() {
        Long id = state.get("collection");
        return id == null ? 0 : id;
    }
    void selectCollection(long id) {
        setCollection(id);
        refreshPersonal();
    }

    void setCollection(long id) {
        state.set("collection",id);
        state.set(pageKey(Screen.COLLECTIONS),0);
    }

    void openCurated(int topic) {
        state.set("curatedTopic",topic);
        open(Screen.CURATED);
    }

    int curatedTopic() {
        Integer topic = state.get("curatedTopic");
        return topic == null ? 0 : topic;
    }

    void selectGuide(int guide) { state.set("guide",guide); }

    boolean editorialDecks() { return Boolean.TRUE.equals(state.get("editorialDecks")); }

    int homeGuideFilter() {
        Integer selection = state.get("homeGuideFilter");
        return selection == null ? 0 : selection;
    }

    void setHomeGuideFilter(int selection) { state.set("homeGuideFilter",selection); }
    void showEditorialDecks(boolean show) { state.set("editorialDecks",show); }

    boolean guideBookmarked(String key) { return preferences.getBoolean("guide." + key,false); }
    void toggleGuideBookmark(String key) {
        preferences.edit().putBoolean("guide." + key,!guideBookmarked(key)).apply();
    }

    int selectedGuide() {
        Integer guide = state.get("guide");
        return guide == null ? 0 : guide;
    }

    private void refreshCuratedCollections() {
        worker.execute(() -> {
            try {
                if (curatedCollections.getValue() != null || disposed) return;
                dictionary.load();
                if (dictionary.status() != DictionaryRepository.Status.AVAILABLE) return;
                var topics = CuratedCollections.load(dictionary);
                main.post(() -> { if (!disposed) curatedCollections.setValue(topics); });
            } catch (RuntimeException failure) {
                android.util.Log.w("LexiFlowDictionary","Could not resolve curated collections",failure);
            }
        });
    }

    void copyCurated(CuratedCollections.Collection source,String name) {
        copySnapshot(name,source.language(),source.words(),Screen.CURATED);
    }

    void practiceCurated(CuratedCollections.Collection source) {
        if (screen() != Screen.CURATED || !studyLanguage.equals(source.language())) return;
        prepareQuiz((library,now) -> practiceWords(library,now,source.language(),source.words()));
    }

    private boolean canPracticeAssignment(GuestApi.Assignment source) {
        return demoTeacher() && demoAssignments.getValue().contains(source)
                || guestAccount != null && guestAccount.student()
                && guestAccount.state.getValue().assignments().contains(source);
    }

    void previewAssignment(GuestApi.Assignment source) {
        Screen origin = screen();
        worker.execute(() -> {
            try {
                var words = assignmentWords(source);
                main.post(() -> {
                    if (disposed || screen() != origin) return;
                    if (!canPracticeAssignment(source) && !(guestAccount != null && guestAccount.teacher()
                            && guestAccount.state.getValue().assignments().contains(source))) return;
                    if (words != null) assignmentPreview.setValue(new AssignmentPreview(source.title(),words));
                    else notifyResult(R.string.guest_assignment_invalid);
                });
            } catch (RuntimeException failure) {
                notifyResult(R.string.guest_assignment_invalid);
            }
        });
    }

    void openAssignmentWord(CuratedCollections.Word word) {
        Screen origin = screen();
        if (!selectLanguage(word.entry().language())) return;
        if (screen() != origin) open(origin);
        openSaved(word.entry().id(),word.sense().id());
    }

    void copyAssignment(GuestApi.Assignment source) {
        if (guestAccount == null || !canPracticeAssignment(source)) return;
        if (!studyLanguage.equals(source.language())) {
            notice.setValue(R.string.language_assignment_scope);
            return;
        }
        Screen origin = screen();
        worker.execute(() -> {
            try {
                var words = assignmentWords(source);
                main.post(() -> {
                    if (disposed || !canPracticeAssignment(source)) return;
                    if (words != null && studyLanguage.equals(source.language())) {
                        copySnapshot(source.title(),source.language(),words,origin);
                    } else notifyResult(R.string.guest_assignment_invalid);
                });
            } catch (RuntimeException failure) {
                notifyResult(R.string.guest_assignment_invalid);
            }
        });
    }

    void practiceAssignment(GuestApi.Assignment source) {
        if (!canPracticeAssignment(source)) return;
        Screen origin = screen();
        if (!selectLanguage(source.language())) return;
        if (screen() != origin) open(origin);
        prepareQuiz((library,now) -> {
            var words = assignmentWords(source);
            return words == null ? List.of() : practiceWords(library,now,source.language(),words);
        });
    }

    private List<PersonalDatabase.Exercise> practiceWords(PersonalDatabase.Library library,long now,
            String language,List<CuratedCollections.Word> words) {
        return personal.runInTransaction(() -> {
            var exercises = new java.util.ArrayList<PersonalDatabase.Exercise>();
            for (var word : words) {
                var item = savedItem(word.entry(),word.sense());
                var exercise = library.quizExercise(library.learn(item,now,language));
                if (exercise != null) {
                    exercise.answer = item.answer;
                    exercise.sourceAnswer = true;
                    exercises.add(exercise);
                }
            }
            exercises.sort(java.util.Comparator.comparing((PersonalDatabase.Exercise row) -> row.studied)
                    .thenComparingLong(row -> row.due));
            return exercises.subList(0,Math.min(40,exercises.size()));
        });
    }

    private List<CuratedCollections.Word> assignmentWords(GuestApi.Assignment source) {
        dictionary.load();
        if (!source.packageHash().equals(dictionary.corpusManifestSha256())
                || !dictionary.installedLanguages().contains(source.language())) return null;
        var result = new java.util.ArrayList<CuratedCollections.Word>();
        for (var item : source.words()) {
            var entry = dictionary.entry(item.entry());
            if (entry == null || !source.language().equals(entry.language())) return null;
            var sense = entry.senses().stream().filter(row -> row.id().equals(item.sense())).findFirst().orElse(null);
            if (sense == null || ArticleDisplay.translations(sense,false).isEmpty()) return null;
            result.add(new CuratedCollections.Word(entry,sense));
        }
        return result;
    }

    record AssignmentCollection(long id,String title,int wordCount) {}

    void assignmentCollections(String language,Consumer<List<AssignmentCollection>> callback) {
        if (screen() != Screen.TEACHER || !canOpenTeacher() || !availableStatisticsLanguages().contains(language)) return;
        worker.execute(() -> {
            try {
                var library = personal.library();
                var collections = library.collections(language).stream()
                        .map(row -> new AssignmentCollection(row.id,row.name,library.collectionSize(row.id)))
                        .collect(java.util.stream.Collectors.toList());
                main.post(() -> {
                    if (!disposed && screen() == Screen.TEACHER && canOpenTeacher()) callback.accept(collections);
                });
            } catch (RuntimeException failure) {
                notifyResult(R.string.personal_error);
            }
        });
    }

    void teacherCollectionWords(String language,Consumer<List<PersonalDatabase.Saved>> callback) {
        if (screen() != Screen.TEACHER || !canOpenTeacher()) return;
        worker.execute(() -> {
            try {
                var words = personal.library().scopedSavedPage(language,false,null,true,500,0);
                main.post(() -> {
                    if (!disposed && screen() == Screen.TEACHER && canOpenTeacher()) callback.accept(words);
                });
            } catch (RuntimeException failure) {
                notifyResult(R.string.personal_error);
            }
        });
    }

    void addTeacherCollectionWords(String language,long collectionId,List<Long> ids,Runnable done) {
        if (screen() != Screen.TEACHER || !canOpenTeacher()) return;
        worker.execute(() -> {
            try {
                personal.runInTransaction(() -> {
                    var library = personal.library();
                    if (library.collections(language).stream().noneMatch(row -> row.id == collectionId)
                            || library.collectionSize(collectionId) != 0 || ids.size() > 500) {
                        throw new IllegalStateException("Assignment collection changed");
                    }
                    for (long id : ids) {
                        var member = new PersonalDatabase.Member();
                        member.collectionId = collectionId;
                        member.savedId = id;
                        if (library.addMember(member) <= 0) throw new IllegalStateException("Invalid collection member");
                    }
                });
                main.post(() -> {
                    if (!disposed && screen() == Screen.TEACHER && canOpenTeacher()) done.run();
                });
            } catch (RuntimeException failure) {
                notifyResult(R.string.personal_error);
            }
        });
    }

    void createAssignment(GuestApi.Link link,long collectionId,String language) {
        boolean demo = demoTeacher();
        if ((!demo && (guestAccount == null || !guestAccount.teacher()))
                || !availableStatisticsLanguages().contains(language)) return;
        worker.execute(() -> {
            try {
                var library = personal.library();
                var catalog = library.collections(language).stream().filter(row -> row.id == collectionId)
                        .findFirst().orElseThrow();
                var saved = library.collectionPage(collectionId,501,0);
                var words = saved.stream().map(row -> new GuestApi.Word(row.entryId,row.senseId))
                        .collect(java.util.stream.Collectors.toList());
                publishAssignment(demo,link,catalog.name,catalog.targetLang,words);
            } catch (RuntimeException failure) {
                notifyResult(R.string.guest_assignment_invalid);
            }
        });
    }

    private void publishAssignment(boolean demo,GuestApi.Link link,String title,String language,List<GuestApi.Word> words) {
        dictionary.load();
        String hash = dictionary.corpusManifestSha256();
        var assignment = new GuestApi.Assignment(java.util.UUID.randomUUID().toString(),title,link.id(),hash,
                language,words,null,0);
        if (words.isEmpty() || words.size()>500 || title.isBlank() || title.length()>120 || hash == null
                || assignmentWords(assignment) == null) {
            notifyResult(R.string.guest_assignment_invalid);
            return;
        }
        main.post(() -> {
            if (disposed) return;
            if (demo && demoTeacher()) {
                var updated = new java.util.ArrayList<>(demoAssignments.getValue());
                updated.add(assignment);
                demoAssignments.setValue(List.copyOf(updated));
            } else if (!demo && guestAccount.teacher() && guestAccount.state.getValue().links().contains(link)) {
                guestAccount.assign(new GuestApi.AssignmentDraft(title,link.id(),hash,language,words));
            }
        });
    }

    void revokeDemoAssignment(GuestApi.Assignment source) {
        if (!demoTeacher()) return;
        demoAssignments.setValue(demoAssignments.getValue().stream().filter(row -> !row.equals(source))
                .collect(java.util.stream.Collectors.toList()));
    }

    void syncAssignment(GuestApi.Assignment source) {
        if (!canPracticeAssignment(source)) return;
        boolean demo = demoTeacher();
        String accountId = demo ? null : guestAccount.accountId();
        if (!demo && !guestAccount.canShareProgress(accountId)) {
            notice.setValue(R.string.guest_shared_progress_blocked);
            return;
        }
        worker.execute(() -> {
            try {
                if (assignmentWords(source) == null) return;
                int count = personal.runInTransaction(() -> {
                    int learned = 0;
                    for (var word : source.words()) {
                        long saved = personal.library().savedId(word.entry(),word.sense());
                        if (saved > 0 && personal.study().mastery(saved).known()) learned++;
                    }
                    return learned;
                });
                main.post(() -> {
                    if (disposed || !canPracticeAssignment(source)) return;
                    if (demo) {
                        demoAssignments.setValue(demoAssignments.getValue().stream().map(row -> row.equals(source)
                                ? new GuestApi.Assignment(row.id(),row.title(),row.linkId(),row.packageHash(),row.language(),
                                        row.words(),count,row.revision()+1) : row).collect(java.util.stream.Collectors.toList()));
                    } else guestAccount.sync(source,count,accountId);
                });
            } catch (RuntimeException failure) {
                notifyResult(R.string.guest_request_error);
            }
        });
    }

    private void copySnapshot(String name,String language,List<CuratedCollections.Word> words,Screen sourceScreen) {
        copySnapshot(name,language,words,sourceScreen,null);
    }

    void copyTeacherCollection(CuratedCollections.Collection source,String name,Runnable done) {
        if (!canOpenTeacher()) return;
        copySnapshot(name,source.language(),source.words(),Screen.TEACHER,done);
    }

    private void copySnapshot(String name,String language,List<CuratedCollections.Word> words,Screen sourceScreen,
                              Runnable teacherDone) {
        if (copyingCurated || screen() != sourceScreen || (teacherDone == null && !studyLanguage.equals(language))) return;
        copyingCurated = true;
        worker.execute(() -> {
            try {
                long id = personal.runInTransaction(() -> {
                    var library = personal.library();
                    var names = library.collections(language).stream().map(existing -> existing.name)
                            .collect(java.util.stream.Collectors.toSet());
                    var collection = new PersonalDatabase.Collection();
                    collection.name = name;
                    collection.targetLang = language;
                    for (int copy=2;names.contains(collection.name);copy++) {
                        collection.name = name + " (" + copy + ")";
                    }
                    long collectionId = library.create(collection);
                    if (collectionId <= 0) throw new IllegalStateException("Could not create collection");
                    long now = System.currentTimeMillis();
                    for (var word : words) {
                        var item = savedItem(word.entry(),word.sense());
                        library.learn(item,now,language);
                        long savedId = library.savedId(item.entryId,item.senseId);
                        var membership = new PersonalDatabase.Member();
                        membership.collectionId = collectionId;
                        membership.savedId = savedId;
                        if (library.addMember(membership) <= 0) throw new IllegalStateException("Could not add word");
                    }
                    return collectionId;
                });
                main.post(() -> {
                    copyingCurated = false;
                    if (disposed || screen() != sourceScreen) return;
                    if (teacherDone != null) {
                        if (canOpenTeacher()) teacherDone.run();
                        return;
                    }
                    if (!studyLanguage.equals(language)) return;
                    setCollection(id);
                    showEditorialDecks(false);
                    if (sourceScreen == Screen.CURATED) show(Screen.COLLECTIONS);
                    else open(Screen.COLLECTIONS);
                    studyNavigation.setValue(true);
                });
            } catch (RuntimeException failure) {
                main.post(() -> {
                    copyingCurated = false;
                    if (!disposed) personalError.setValue(true);
                });
            }
        });
    }

    private String pageKey(Screen screen) { return searchKey("personalPage." + screen.name()); }

    private int personalPage(Screen screen) {
        Integer page = state.get(pageKey(screen));
        return page == null ? 0 : page;
    }

    void changePersonalPage(int page) {
        state.set(pageKey(screen()),page);
        refreshPersonal();
    }

    private boolean notesOnly() { return Boolean.TRUE.equals(state.get("notesOnly")); }
    private boolean alphabetical() { return Boolean.TRUE.equals(state.get("savedAlphabetical")); }
    int savedMasteryFilter() {
        Integer filter = state.get(searchKey("savedMasteryFilter"));
        return filter == null ? 0 : filter;
    }

    void setSavedMasteryFilter(int filter) {
        state.set(searchKey("savedMasteryFilter"),filter);
        changePersonalPage(0);
    }

    void toggleSavedOrder() {
        state.set("savedAlphabetical",!alphabetical());
        changePersonalPage(0);
    }

    String savedQuery() {
        String value = state.get(searchKey("savedQuery"));
        return value == null ? "" : value;
    }

    void setSavedQuery(String value) {
        if (value.equals(savedQuery())) return;
        state.set(searchKey("savedQuery"),value);
        state.set(pageKey(Screen.VOCABULARY),0);
        if (main == null) return;
        if (scheduledPersonalSearch != null) main.removeCallbacks(scheduledPersonalSearch);
        scheduledPersonalSearch = () -> {
            if (screen() == Screen.VOCABULARY) refreshPersonal();
        };
        main.postDelayed(scheduledPersonalSearch,250);
    }

    static String savedPattern(String query) {
        String cleaned = query.trim();
        if (cleaned.isEmpty()) return null;
        var pattern = new StringBuilder("*");
        cleaned.codePoints().forEach(code -> {
            int lower = Character.toLowerCase(code);
            int upper = Character.toUpperCase(code);
            if (lower != upper) {
                pattern.append('[').appendCodePoint(lower).appendCodePoint(upper).append(']');
            } else {
                switch (code) {
                    case '*' -> pattern.append("[*]");
                    case '?' -> pattern.append("[?]");
                    case '[' -> pattern.append("[[]");
                    default -> pattern.appendCodePoint(code);
                }
            }
        });
        return pattern.append('*').toString();
    }

    void toggleNotesFilter() {
        state.set("notesOnly",!notesOnly());
        changePersonalPage(0);
    }

    void deleteCollection(long id) {
        changePersonal(library -> {
            library.deleteCollection(id);
            main.post(() -> {
                if (!disposed && screen() == Screen.COLLECTIONS && collection() == id) selectCollection(0);
            });
        });
    }


    @Override protected void onCleared() {
        if (guestAccount != null) guestAccount.close();
        if (worker != null) {
            disposed = true;
            ++request;
            if (scheduled != null) main.removeCallbacks(scheduled);
            if (scheduledPersonalSearch != null) main.removeCallbacks(scheduledPersonalSearch);
            var quiz = quiz();
            worker.execute(() -> {
                try {
                    if (quiz != null && quiz.studyId() != null) {
                        personal.closeStudy(quiz.studyId(),StudyJournal.CloseReason.INTERRUPTED,System.currentTimeMillis());
                    }
                } catch (RuntimeException failure) {
                    android.util.Log.w("LexiFlowStudy", "Could not close study session", failure);
                } finally {
                    dictionary.close();
                    personal.close();
                }
            });
            worker.shutdown();
        }
    }

    Screen screen() {
        return savedScreen("screen");
    }

    private Screen savedScreen(String key) {
        String name = state.get(key);
        return name == null ? Screen.SEARCH : Screen.valueOf(name);
    }

    void open(Screen next) {
        Screen current = screen();
        if (next != current && (next == Screen.SETTINGS || next == Screen.VOCABULARY
                || next == Screen.COLLECTIONS || next == Screen.PROGRESS || next == Screen.CURATED
                || next == Screen.ASSIGNMENTS)) {
            Screen origin = current == Screen.STUDY_PREP && next == Screen.SETTINGS
                    ? (preparationOrigin == null ? Screen.REVIEW : preparationOrigin) : current;
            state.set("origin." + next.name(), origin.name());
        }
        show(next);
    }

    private void show(Screen next) {
        if (next == Screen.TEACHER && !canOpenTeacher()) next = Screen.PROFILE;
        if (screen() == Screen.STUDY_PREP && next != Screen.STUDY_PREP) discardPreparation();
        state.set("screen", next.name());
        if ((next == Screen.SEARCH || next == Screen.PROGRESS) && worker != null) refreshHomeCollections();
        refresh(false);
    }

    private void refreshHomeCollections() {
        String language = studyLanguage;
        worker.execute(() -> {
            try {
                var collections = personal.library().collections(language);
                var preview = new java.util.ArrayList<>(collections.subList(0,Math.min(collections.size(),3)));
                var journal = personal.study();
                var ranks = personal.runInTransaction(() -> LearningRanks.summarize(journal.knownLemmaCount(null),
                        app.lexiflow.data.StudyLanguages.SUPPORTED.stream().map(journal::knownLemmaCount)
                                .collect(java.util.stream.Collectors.toList())));
                main.post(() -> {
                    if (disposed || !language.equals(studyLanguage)) return;
                    homeCollections.setValue(preview);
                    homeRanks.setValue(ranks);
                });
            } catch (RuntimeException failure) {
                android.util.Log.w("LexiFlowDictionary","Could not load collection shortcuts",failure);
            }
        });
    }

    void back() {
        Screen current = screen();
        if (current == Screen.GUIDES && selectedGuide() != 0) {
            selectGuide(0);
            return;
        }
        if (current == Screen.STUDY_PREP) {
            show(preparationOrigin == null ? Screen.REVIEW : preparationOrigin);
            return;
        }
        if (current == Screen.COLLECTIONS && collection() != 0) {
            selectCollection(0);
            return;
        }
        String savedOrigin = state.get("savedOrigin");
        if (current == Screen.ENTRY && savedOrigin != null) {
            state.remove("savedOrigin");
            show(Screen.valueOf(savedOrigin));
            return;
        }
        String origin = state.remove("origin." + current.name());
        if (origin == null && current == Screen.SETTINGS) origin = state.remove("settingsOrigin");
        show(origin == null ? (current.parent() == current ? Screen.SEARCH : current.parent()) : Screen.valueOf(origin));
    }

    void openSaved(String entryId,String senseId) {
        state.set("savedOrigin",screen().name());
        select(entryId,senseId);
    }

    String query() {
        String draft = state.get(searchKey("query"));
        return draft == null ? "" : draft;
    }

    void setQuery(String query) {
        if (query.equals(query())) return;
        setSearchScroll(0);
        state.set(searchKey("query"), query);
        refresh(true);
    }

    List<String> searchHistory() {
        if (preferences == null) return List.of();
        var result = new java.util.ArrayList<String>();
        try {
            var items = new org.json.JSONArray(preferences.getString("history."+studyLanguage,"[]"));
            for (int i=0;i<Math.min(items.length(),8);i++) result.add(items.getString(i));
        } catch (org.json.JSONException invalid) { return List.of(); }
        return result;
    }

    void recordSearch() {
        String value = query().trim();
        if (value.isEmpty()) return;
        var history = new java.util.LinkedHashSet<String>();
        history.add(value);
        history.addAll(searchHistory());
        storeHistory(history);
    }

    void removeSearchHistory(String value) {
        var history = new java.util.LinkedHashSet<>(searchHistory());
        history.remove(value);
        storeHistory(history);
    }

    void clearSearchHistory() { preferences.edit().remove("history."+studyLanguage).apply(); }

    private void storeHistory(java.util.Collection<String> history) {
        var items = new org.json.JSONArray();
        for (String item : history) {
            if (items.length() == 8) break;
            items.put(item);
        }
        preferences.edit().putString("history."+studyLanguage,items.toString()).apply();
    }
}
