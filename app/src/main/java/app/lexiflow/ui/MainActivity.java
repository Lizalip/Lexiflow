package app.lexiflow.ui;

import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.view.inputmethod.InputMethodManager;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.LinearLayout;
import android.widget.EditText;
import android.widget.Toast;
import androidx.activity.OnBackPressedCallback;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.lifecycle.ViewModelProvider;
import app.lexiflow.R;
import app.lexiflow.data.AppEdition;
import app.lexiflow.data.DictionaryRepository;
import app.lexiflow.data.LocalDictionaryRepository;
import app.lexiflow.data.PersonalDatabase;
import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.bottomnavigation.BottomNavigationView;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.textfield.TextInputEditText;

public final class MainActivity extends AppCompatActivity {
    private FoundationViewModel model;
    private MaterialToolbar toolbar;
    private BottomNavigationView navigation;
    private TextInputEditText query;
    private TextInputEditText savedQuery;
    private OfflinePronunciation pronunciation;
    private int guideCategory;
    private String guideLanguage;
    private java.time.YearMonth calendarMonth = java.time.YearMonth.now();
    private Integer restoredPersonalScroll;
    private final OnBackPressedCallback back = new OnBackPressedCallback(false) {
        @Override public void handleOnBackPressed() {
            model.back();
            render();
        }
    };

    @Override protected void attachBaseContext(android.content.Context base) {
        Appearance.read(base).apply();
        super.attachBaseContext(InterfaceLanguage.read(base).wrap(base));
    }

    @Override protected void onCreate(Bundle savedState) {
        super.onCreate(savedState);
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        setContentView(R.layout.activity_main);
        View root = findViewById(R.id.root);
        boolean light = (getResources().getConfiguration().uiMode & android.content.res.Configuration.UI_MODE_NIGHT_MASK)
                != android.content.res.Configuration.UI_MODE_NIGHT_YES;
        var bars = WindowCompat.getInsetsController(getWindow(),root);
        bars.setAppearanceLightStatusBars(light);
        bars.setAppearanceLightNavigationBars(light);
        ViewCompat.setOnApplyWindowInsetsListener(root, (view, insets) -> {
            Insets safe = insets.getInsets(WindowInsetsCompat.Type.systemBars()
                    | WindowInsetsCompat.Type.displayCutout() | WindowInsetsCompat.Type.ime());
            view.setPadding(safe.left, safe.top, safe.right, safe.bottom);
            return WindowInsetsCompat.CONSUMED;
        });

        model = new ViewModelProvider(this).get(FoundationViewModel.class);
        model.connect(this);
        if (savedState != null) {
            if (savedState.containsKey("personalScroll")) restoredPersonalScroll = savedState.getInt("personalScroll");
            guideCategory = savedState.getInt("guideCategory");
            guideLanguage = savedState.getString("guideLanguage");
            calendarMonth = java.time.YearMonth.parse(savedState.getString("calendarMonth",calendarMonth.toString()));
        }
        toolbar = findViewById(R.id.toolbar);
        navigation = findViewById(R.id.navigation);
        query = findViewById(R.id.query);
        query.setText(model.query());
        query.setSelection(query.length());
        query.setOnEditorActionListener((view,action,event) -> {
            if (action != android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH) return false;
            model.recordSearch();
            getSystemService(InputMethodManager.class).hideSoftInputFromWindow(query.getWindowToken(),0);
            query.clearFocus();
            model.refresh(false);
            return true;
        });
        query.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                model.setQuery(s.toString());
            }
            @Override public void afterTextChanged(Editable text) {}
        });
        savedQuery = findViewById(R.id.saved_query);
        savedQuery.setText(model.savedQuery());
        savedQuery.setSelection(savedQuery.length());
        savedQuery.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s,int start,int count,int after) {}
            @Override public void onTextChanged(CharSequence s,int start,int before,int count) {
                model.setSavedQuery(s.toString());
            }
            @Override public void afterTextChanged(Editable text) {}
        });
        navigation.setOnItemSelectedListener(item -> {
            int id = item.getItemId();
            if (id == R.id.teacher && !model.canOpenTeacher()) return false;
            open(id == R.id.search ? Screen.SEARCH : id == R.id.review ? Screen.REVIEW
                    : id == R.id.teacher ? Screen.TEACHER : Screen.PROFILE);
            return true;
        });
        toolbar.setOnMenuItemClickListener(item -> {
            if (item.getItemId() == R.id.vocabulary_collections) open(Screen.COLLECTIONS);
            else if (item.getItemId() == R.id.vocabulary_display) vocabularyDisplay();
            else open(Screen.SETTINGS);
            return true;
        });
        toolbar.setNavigationOnClickListener(v -> back.handleOnBackPressed());
        findViewById(R.id.action).setOnClickListener(v -> open(model.screen().detail()));
        getOnBackPressedDispatcher().addCallback(this, back);
        findViewById(R.id.direction).setOnClickListener(v -> model.toggleDirection());
        findViewById(R.id.study_language).setOnClickListener(v -> chooseStudyLanguage());
        findViewById(R.id.home_vocabulary).setOnClickListener(v -> open(Screen.VOCABULARY));
        findViewById(R.id.home_collections).setOnClickListener(v -> openCollection(0));
        model.dictionaryView.observe(this, view -> renderDictionary());
        model.homeCollections.observe(this, rows -> renderHomeCollections());
        model.curatedCollections.observe(this, collections -> {
            if (model.screen() == Screen.COLLECTIONS || model.screen() == Screen.CURATED) renderPersonal();
            else renderHomeCollections();
        });
        model.homeRanks.observe(this, ranks -> {
            if (model.screen() == Screen.PROGRESS || model.screen() == Screen.STUDY
                    && model.quiz() != null && model.quiz().finished()) renderPersonal();
            else renderHomeRank();
        });
        model.activation.observe(this,stage -> {
            var view = model.dictionaryView.getValue();
            if (view != null && view.status() == DictionaryRepository.Status.LOADING) renderDictionary();
        });
        model.personalView.observe(this, view -> renderPersonal());
        model.demoAssignments.observe(this, assignments -> {
            if (model.screen() == Screen.TEACHER) renderPersonal();
        });
        model.assignmentPreview.observe(this, preview -> {
            if (preview == null) return;
            model.assignmentPreview.setValue(null);
            String[] words = preview.words().stream().map(word -> word.entry().spelling()+" · "
                    + String.join(" · ",ArticleDisplay.translations(word.sense(),true)))
                    .toArray(String[]::new);
            new MaterialAlertDialogBuilder(this).setTitle(preview.title()).setItems(words,(dialog,which) -> {
                var word = preview.words().get(which);
                model.openAssignmentWord(word);
                render();
            }).setNegativeButton(android.R.string.cancel,null).show();
        });
        var account = model.guestAccount();
        if (account != null) {
            account.state.observe(this, state -> {
                if (!updateTeacherNavigation()) return;
                if (model.screen() == Screen.PROFILE || model.screen() == Screen.TEACHER
                        || model.screen() == Screen.ASSIGNMENTS || model.screen() == Screen.REVIEW) renderPersonal();
            });
            account.invitation.observe(this, link -> {
                if (link == null) return;
                account.invitation.setValue(null);
                if (model.screen() != Screen.PROFILE && model.screen() != Screen.ASSIGNMENTS) return;
                var send = new android.content.Intent(android.content.Intent.ACTION_SEND)
                        .setType("text/plain").putExtra(android.content.Intent.EXTRA_TEXT,link);
                startActivity(android.content.Intent.createChooser(send,getString(R.string.guest_invite)));
            });
        }
        model.quizUpdated.observe(this, value -> {
            if (model.screen() == Screen.SETTINGS) renderDictionary();
            else renderPersonal();
        });
        model.studyNavigation.observe(this, changed -> {
            if (Boolean.TRUE.equals(changed)) {
                model.studyNavigation.setValue(false);
                render();
            }
        });
        model.personalError.observe(this, error -> {
            if (Boolean.TRUE.equals(error)) {
                Toast.makeText(this,R.string.personal_error,Toast.LENGTH_SHORT).show();
                model.personalError.setValue(false);
            }
        });
        model.notice.observe(this, message -> {
            if (message == null) return;
            Toast.makeText(this,message,Toast.LENGTH_SHORT).show();
            model.notice.setValue(null);
        });
        render();
        model.refresh(false);
        if (model.edition() == AppEdition.DEMO && !model.demoEditionChosen()) chooseDemoEdition();
    }

    private void chooseDemoEdition() {
        new MaterialAlertDialogBuilder(this).setTitle(R.string.demo_edition_title)
                .setMessage(R.string.demo_edition_description)
                .setNegativeButton(R.string.demo_choose_free,(dialog,which) -> applyDemoEdition(false,false))
                .setPositiveButton(R.string.demo_choose_premium,(dialog,which) ->
                        new MaterialAlertDialogBuilder(this).setTitle(R.string.demo_choose_role)
                                .setItems(R.array.demo_roles,(roleDialog,role) -> applyDemoEdition(true,role == 1))
                                .setCancelable(false).show())
                .setCancelable(false).show();
    }

    private void applyDemoEdition(boolean premium,boolean teacher) {
        model.chooseDemoEdition(premium,teacher);
        render();
    }

    private void open(Screen screen) {
        rememberSearchPosition();
        if (screen != Screen.SETTINGS) {
            restoredPersonalScroll = null;
        } else if (model.screen() == Screen.VOCABULARY || model.screen() == Screen.COLLECTIONS) {
            restoredPersonalScroll = findViewById(R.id.scroll).getScrollY();
        }
        var input = savedQuery.hasFocus() ? savedQuery : query;
        getSystemService(InputMethodManager.class).hideSoftInputFromWindow(input.getWindowToken(), 0);
        query.clearFocus();
        savedQuery.clearFocus();
        model.open(screen);
        render();
    }

    private void openCollection(long id) {
        model.setCollection(id);
        open(Screen.COLLECTIONS);
    }

    private void render() {
        if (!updateTeacherNavigation()) return;
        Screen screen = model.screen();
        if (pronunciation != null) pronunciation.stop();
        boolean nested = screen.parent() != screen;
        back.setEnabled(screen != Screen.SEARCH);
        toolbar.setVisibility(nested ? View.VISIBLE : View.GONE);
        if (nested) {
            toolbar.setNavigationIcon(R.drawable.ic_back);
            toolbar.setNavigationContentDescription(R.string.back);
        } else {
            toolbar.setNavigationIcon(null);
        }
        toolbar.getMenu().findItem(R.id.settings).setVisible(screen != Screen.SETTINGS && screen != Screen.STUDY_PREP
                && screen != Screen.FLASHCARDS);
        toolbar.getMenu().findItem(R.id.vocabulary_collections).setVisible(screen == Screen.VOCABULARY);
        toolbar.getMenu().findItem(R.id.vocabulary_display).setVisible(screen == Screen.VOCABULARY);
        navigation.setVisibility(nested ? View.GONE : View.VISIBLE);
        if (!nested) {
            int id = screen == Screen.SEARCH ? R.id.search : screen == Screen.REVIEW ? R.id.review
                    : screen == Screen.TEACHER ? R.id.teacher : R.id.profile;
            navigation.getMenu().findItem(id).setChecked(true);
        }
        TextView pageTitle = findViewById(R.id.title);
        pageTitle.setText(screen.title);
        applyHeading(pageTitle,R.style.EditorialPageHeading);
        ((LinearLayout.LayoutParams)pageTitle.getLayoutParams()).bottomMargin = dp(12);
        boolean showTitle = screen != Screen.SEARCH && screen != Screen.ENTRY && screen != Screen.STUDY
                && (screen != Screen.COLLECTIONS || model.collection()==0);
        findViewById(R.id.title).setVisibility(showTitle ? View.VISIBLE : View.GONE);
        findViewById(R.id.study_next).setVisibility(View.GONE);
        findViewById(R.id.screen_panel).setVisibility(screen == Screen.COLLECTIONS || screen == Screen.STUDY || screen == Screen.STUDY_PREP
                || screen == Screen.REVIEW || screen == Screen.PROFILE || screen == Screen.TEACHER
                || screen == Screen.ASSIGNMENTS || screen == Screen.ABOUT || screen == Screen.CURATED
                || screen == Screen.GUIDES ? View.GONE : View.VISIBLE);
        setTitle(screen == Screen.ENTRY ? R.string.app_name : screen.title);
        findViewById(R.id.pair).setVisibility(View.GONE);
        findViewById(R.id.dictionary_header).setVisibility(screen == Screen.SEARCH ? View.VISIBLE : View.GONE);
        findViewById(R.id.saved_query_box).setVisibility(screen == Screen.VOCABULARY ? View.VISIBLE : View.GONE);
        ((TextView) findViewById(R.id.panel_title)).setText(screen.heading == 0 ? "" : getString(screen.heading));
        ((TextView) findViewById(R.id.body)).setText(screen.body == 0 ? "" : getString(screen.body));
        MaterialButton action = findViewById(R.id.action);
        action.getLayoutParams().width = screen == Screen.VOCABULARY
                ? android.view.ViewGroup.LayoutParams.MATCH_PARENT : android.view.ViewGroup.LayoutParams.WRAP_CONTENT;
        action.setVisibility(screen.action == 0 || screen == Screen.VOCABULARY || screen == Screen.REVIEW
                ? View.GONE : View.VISIBLE);
        if (screen.action != 0) action.setText(screen.action);
        ((ScrollView) findViewById(R.id.scroll)).scrollTo(0, 0);
        renderDictionary();
        renderPersonal();
    }

    private boolean updateTeacherNavigation() {
        boolean permitted = model.canOpenTeacher();
        navigation.getMenu().findItem(R.id.teacher).setVisible(permitted);
        if (!permitted && model.screen() == Screen.TEACHER) {
            open(Screen.PROFILE);
            Toast.makeText(this,R.string.guest_teacher_premium_required,Toast.LENGTH_SHORT).show();
            return false;
        }
        return true;
    }

    private void renderDictionary() {
        Screen screen = model.screen();
        if (screen == Screen.SEARCH && !model.query().contentEquals(query.getText())) {
            query.setText(model.query());
            query.setSelection(query.length());
        }
        TextView heading = findViewById(R.id.panel_title);
        TextView body = findViewById(R.id.body);
        MaterialButton direction = findViewById(R.id.direction);
        LinearLayout rows = findViewById(R.id.results);
        String label = searchDirection(model.reverse());
        direction.setText(label);
        direction.setContentDescription(getString(R.string.direction_accessibility,label));
        MaterialButton language = findViewById(R.id.study_language);
        language.setVisibility(model.availableStatisticsLanguages().size() > 1 ? View.VISIBLE : View.GONE);
        language.setText(model.studyLanguage().toUpperCase(java.util.Locale.ROOT));
        language.setContentDescription(getString(R.string.study_language)+" · "+languageName(model.studyLanguage()));
        renderHomeCollections();
        renderHomeRank();
        var state = model.dictionaryView.getValue();
        if (state == null) return;
        if (screen == Screen.SETTINGS) {
            rows.removeAllViews();
            addOutlineAction(rows,getString(R.string.appearance_setting,getString(appearanceLabel(Appearance.read(this)))),
                    this::chooseAppearance);
            addOutlineAction(rows,getString(R.string.interface_language),this::chooseInterfaceLanguage);
            addOutlineAction(rows,getString(R.string.mastery_display) + " · " + getString(masteryModeLabel(model.masteryMode())),
                    this::chooseMasteryMode);
            addOutlineAction(rows,getString(R.string.study_language)+" · "+languageName(model.studyLanguage()),
                    this::chooseStudyLanguage);
            if (model.directStudy()) {
                addSectionHeading(rows,getString(R.string.editorial_learning_settings));
                var settings = model.studySettings();
                if (settings.premium()) {
                    addOutlineAction(rows,getString(R.string.quiz_length,settings.limit()),this::chooseStudyLength);
                    addOutlineAction(rows,getString(R.string.study_enabled_types),this::chooseStudyTypes);
                } else {
                    addDetail(rows,getString(R.string.study_free_mode)+" · "+getString(R.string.quiz_length,settings.limit()));
                }
            }
            heading.setText(switch (state.status()) {
                case AVAILABLE -> R.string.dictionary_available;
                case MISSING -> R.string.no_installed_dictionary;
                case LOADING -> dictionaryLoadingLabel();
                case ERROR -> R.string.dictionary_error;
                case CORRUPTED -> R.string.dictionary_corrupted;
                case INCOMPATIBLE -> R.string.dictionary_incompatible;
            });
            if (LocalDictionaryRepository.isResearchProfile(this)) {
                addSectionHeading(rows,getString(R.string.research_details));
                if (isMultilingualPilot()) addDetail(rows,getString(R.string.dictionary_pilot_details));
                addDetail(rows,state.corpusVersion() == null ? getString(R.string.research_corpus_notice)
                        : getString(R.string.research_corpus_version_notice,
                                getString(R.string.research_corpus_notice),state.corpusVersion()));
            }
            if (state.status() != DictionaryRepository.Status.LOADING
                    && !LocalDictionaryRepository.isResearchProfile(this)
                    && (getApplicationInfo().flags & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0) {
                addAction(rows,getString(R.string.install_debug_v2),() -> model.installBundledV2());
            }
            return;
        }
        if (screen != Screen.SEARCH && screen != Screen.ENTRY) return;
        rows.removeAllViews();
        findViewById(R.id.screen_panel).setVisibility(View.VISIBLE);
        heading.setText(screen.heading);
        body.setText(screen.body);
        if (screen == Screen.ENTRY && state.entry() != null) {
            findViewById(R.id.screen_panel).setVisibility(View.GONE);
            renderEntry(rows,state);
            return;
        }
        if (screen == Screen.SEARCH) {
            findViewById(R.id.action).setVisibility(state.status() == DictionaryRepository.Status.MISSING
                    ? View.VISIBLE : View.GONE);
        }
        switch (state.status()) {
            case LOADING -> { heading.setText(dictionaryLoadingLabel()); body.setText(""); }
            case MISSING -> { }
            case INCOMPATIBLE -> { heading.setText(R.string.dictionary_incompatible); body.setText(""); }
            case CORRUPTED -> { heading.setText(R.string.dictionary_corrupted); body.setText(""); }
            case ERROR -> { heading.setText(R.string.dictionary_error); body.setText(""); }
            case AVAILABLE -> {
                if (screen == Screen.ENTRY) {
                    heading.setText(R.string.entry_unavailable);
                    body.setText("");
                    return;
                }
                boolean empty = model.query().trim().isEmpty();
                findViewById(R.id.screen_panel).setVisibility(!empty && state.hits().isEmpty() ? View.VISIBLE : View.GONE);
                if (!empty && state.hits().isEmpty()) {
                    heading.setText(R.string.dictionary_no_hits);
                    body.setText(R.string.search_no_match_help);
                    addOutlineAction(rows,getString(R.string.try_other_direction),model::toggleDirection);
                    addOutlineAction(rows,getString(R.string.clear_search),() -> query.setText(""));
                }
                for (var hit : state.hits()) {
                    View result = wordRow(rows,hit.spelling(),searchPreview(hit),hit.language(),() -> {
                        model.recordSearch();
                        rememberSearchPosition();
                        getSystemService(InputMethodManager.class).hideSoftInputFromWindow(query.getWindowToken(), 0);
                        query.clearFocus();
                        model.select(hit.entryId(),hit.senseId());
                        render();
                    });
                    result.setTag(hit.senseId());
                    addMasteryRing(result.findViewById(R.id.result_line),state.hitMastery().get(hit));
                }
                ScrollView scroll = findViewById(R.id.scroll);
                scroll.post(() -> {
                    if (model.screen() == Screen.SEARCH && model.dictionaryView.getValue() == state) {
                        scroll.scrollTo(0, model.searchScroll());
                    }
                });
            }
        }
    }

    private void chooseStudyLanguage() {
        var choices = app.lexiflow.data.StudyLanguages.SUPPORTED.stream()
                .filter(model.availableStatisticsLanguages()::contains).collect(java.util.stream.Collectors.toList());
        if (choices.isEmpty()) return;
        String[] names = choices.stream().map(this::languageName).toArray(String[]::new);
        new MaterialAlertDialogBuilder(this).setTitle(R.string.study_language)
                .setSingleChoiceItems(names,choices.indexOf(model.studyLanguage()),(dialog,which) -> {
                    dialog.dismiss();
                    rememberSearchPosition();
                    if (model.selectLanguage(choices.get(which))) {
                        query.setText(model.query());
                        query.setSelection(query.length());
                        savedQuery.setText(model.savedQuery());
                        render();
                    }
                }).setNegativeButton(android.R.string.cancel,null).show();
    }

    private boolean isMultilingualPilot() {
        var view = model.dictionaryView.getValue();
        return view != null && LocalDictionaryRepository.MULTILINGUAL_PILOT.equals(view.corpusVersion());
    }

    private String languageName(String code) {
        String name = java.util.Locale.forLanguageTag(code).getDisplayLanguage(interfaceLocale());
        return name.isEmpty() ? code : name.substring(0,1).toUpperCase(java.util.Locale.ROOT)+name.substring(1);
    }

    private String searchDirection(boolean reverse) {
        String code = model.studyLanguage();
        String study = languageName(code);
        String russian = languageName("ru");
        return getString(R.string.search_direction_pair,reverse ? russian : study,reverse ? study : russian);
    }

    private void renderHomeCollections() {
        boolean show = model.screen() == Screen.SEARCH && model.query().trim().isEmpty();
        findViewById(R.id.home_shortcuts).setVisibility(show ? View.VISIBLE : View.GONE);
        LinearLayout rows = findViewById(R.id.home_collection_rows);
        LinearLayout guide = findViewById(R.id.home_guide);
        guide.setVisibility(show ? View.VISIBLE : View.GONE);
        guide.removeAllViews();
        if (show) {
            var header = new LinearLayout(this);
            header.setGravity(android.view.Gravity.CENTER_VERTICAL);
            var heading = new TextView(this);
            applyHeading(heading,R.style.PanelHeading);
            heading.setTextSize(21);
            heading.setAccessibilityHeading(true);
            heading.setText(R.string.editorial_home_guides);
            header.addView(heading,new LinearLayout.LayoutParams(0,-2,1));
            var all = addOutlineAction(header,getString(R.string.home_all_articles),() -> {
                model.selectGuide(0);
                open(Screen.GUIDES);
            });
            all.setLayoutParams(new LinearLayout.LayoutParams(-2,-2));
            all.setContentDescription(getString(R.string.editorial_all_guides));
            guide.addView(header);
            guide.setBackground(roundedSurface(R.color.blue_pearl,20));
            guide.setPadding(dp(12),dp(8),dp(12),dp(10));
            var filters = new com.google.android.material.chip.ChipGroup(this);
            filters.setSingleLine(true);
            filters.setSingleSelection(true);
            filters.setSelectionRequired(true);
            int[] labels = {R.string.guides_all,R.string.home_guides_methods,R.string.guides_app};
            int[] ids = {R.id.home_filter_all,R.id.home_filter_methods,R.id.home_filter_app};
            for (int index = 0; index < labels.length; index++) {
                var chip = (com.google.android.material.chip.Chip)getLayoutInflater()
                        .inflate(R.layout.home_guide_filter,filters,false);
                chip.setId(ids[index]);
                chip.setText(labels[index]);
                filters.addView(chip);
            }
            filters.check(ids[model.homeGuideFilter()]);
            var filterScroll = new android.widget.HorizontalScrollView(this);
            filterScroll.setHorizontalScrollBarEnabled(false);
            filterScroll.addView(filters);
            guide.addView(filterScroll);
            var scroll = new android.widget.HorizontalScrollView(this);
            scroll.setHorizontalScrollBarEnabled(false);
            var shelf = new LinearLayout(this);
            scroll.addView(shelf);
            guide.addView(scroll);
            renderGuideCards(shelf);
            filters.setOnCheckedStateChangeListener((group,checked) -> {
                if (checked.isEmpty()) return;
                for (int index = 0; index < ids.length; index++) {
                    if (ids[index] == checked.get(0)) model.setHomeGuideFilter(index);
                }
                scroll.scrollTo(0,0);
                renderGuideCards(shelf);
            });
            if (!model.searchHistory().isEmpty()) addTextAction(guide,R.string.search_history,this::showSearchHistory);
        }
        var local = model.homeCollections.getValue();
        var collections = local == null ? java.util.List.<PersonalDatabase.Collection>of() : local;
        boolean hasPreview = show && !collections.isEmpty();
        rows.setVisibility(hasPreview ? View.VISIBLE : View.GONE);
        if (!hasPreview) return;
        rows.removeAllViews();
        rows.setBackground(roundedSurface(R.color.editorial_surface,20));
        rows.setPadding(dp(12),dp(8),dp(12),dp(8));
        var header = new LinearLayout(this);
        header.setGravity(android.view.Gravity.CENTER_VERTICAL);
        var heading = new TextView(this);
        applyHeading(heading,R.style.PanelHeading);
        heading.setText(R.string.home_collection_heading);
        heading.setTextSize(21);
        heading.setAccessibilityHeading(true);
        header.addView(heading,new LinearLayout.LayoutParams(0,-2,1));
        var all = addOutlineAction(header,getString(R.string.guides_all),() -> openCollection(0));
        all.setContentDescription(getString(R.string.home_all_collections));
        all.setLayoutParams(new LinearLayout.LayoutParams(-2,-2));
        rows.addView(header);
        for (var collection : collections) {
            View row = navigationRow(rows,R.drawable.ic_folder,collection.name,"",false,() -> openCollection(collection.id));
            TextView title = row.findViewById(R.id.row_title);
            title.setMaxLines(1);
            title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        }
    }

    private void renderGuideCards(LinearLayout shelf) {
            shelf.removeAllViews();
        var category = switch (model.homeGuideFilter()) {
            case 1 -> LearningGuides.Category.LANGUAGES;
            case 2 -> LearningGuides.Category.APP;
            default -> null;
        };
        for (var article : LearningGuides.visible(model.studyLanguage(),category)) {
            var card = new com.google.android.material.card.MaterialCardView(this);
            card.setCardElevation(0f);
            card.setRadius(dp(14));
            card.setStrokeWidth(dp(1));
            card.setStrokeColor(getColor(R.color.editorial_divider));
            card.setCardBackgroundColor(getColor(R.color.paper));
            var tile = new LinearLayout(this);
            tile.setOrientation(LinearLayout.VERTICAL);
            tile.setPadding(dp(10),dp(8),dp(10),dp(8));
            boolean tablet = getResources().getConfiguration().smallestScreenWidthDp >= 600;
            var params = new LinearLayout.LayoutParams(dp(tablet ? 185 : 152),-2);
            params.setMarginEnd(dp(12));
            shelf.addView(card,params);
            card.addView(tile);
            var illustration = editorialImage(EditorialArt.guide(article.title()),tablet ? 92 : 72,tablet ? 78 : 64);
            ((LinearLayout.LayoutParams)illustration.getLayoutParams()).gravity = android.view.Gravity.CENTER_HORIZONTAL;
            tile.addView(illustration);
            var title = inflateArticleDetail(tile);
            title.setText(article.title());
            title.setTextIsSelectable(false);
            title.setClickable(false);
            title.setFocusable(false);
            title.setGravity(android.view.Gravity.CENTER_HORIZONTAL);
            title.setLines(3);
            title.setEllipsize(android.text.TextUtils.TruncateAt.END);
            var titleLayout = new LinearLayout.LayoutParams(-1,-2);
            titleLayout.topMargin = dp(8);
            tile.addView(title,titleLayout);
            card.setContentDescription(getString(article.title()));
            card.setFocusable(true);
            card.setOnClickListener(v -> openGuide(article.title()));
        }
    }

    private void applyHeading(TextView view,int appearance) {
        view.setTextAppearance(appearance);
        view.setTypeface(androidx.core.content.res.ResourcesCompat.getFont(this,R.font.literata));
    }

    private java.util.Locale interfaceLocale() {
        return getResources().getConfiguration().getLocales().get(0);
    }

    private void chooseInterfaceLanguage() {
        var current = InterfaceLanguage.read(this);
        String[] choices = {getString(R.string.interface_russian),getString(R.string.interface_english)};
        new MaterialAlertDialogBuilder(this).setTitle(R.string.interface_language)
                .setSingleChoiceItems(choices,current.ordinal(),(dialog,index) -> {
                    dialog.dismiss();
                    var selected = InterfaceLanguage.values()[index];
                    if (selected == current) return;
                    rememberSearchPosition();
                    selected.save(this);
                    recreate();
                }).setNegativeButton(android.R.string.cancel,null).show();
    }

    private java.util.List<CuratedCollections.Collection> currentCuratedTopics() {
        var topics = model.curatedCollections.getValue();
        return topics == null ? java.util.List.of() : topics.stream()
                .filter(topic -> topic.language().equals(model.studyLanguage()))
                .collect(java.util.stream.Collectors.toList());
    }

    private void showSearchHistory() {
        var history = model.searchHistory();
        if (history.isEmpty()) return;
        var labels = new android.widget.ArrayAdapter<>(this,android.R.layout.simple_list_item_1,history);
        new MaterialAlertDialogBuilder(this).setTitle(R.string.search_history)
                .setAdapter(labels,(dialog,which) -> {
                    String item = history.get(which);
                    new MaterialAlertDialogBuilder(this).setTitle(item)
                            .setPositiveButton(R.string.search_history_open,(choice,action) -> {
                                query.setText(item);
                                query.setSelection(query.length());
                                model.recordSearch();
                            }).setNeutralButton(R.string.search_history_remove,(choice,action) -> {
                                model.removeSearchHistory(item);
                                renderHomeCollections();
                                showSearchHistory();
                            }).setNegativeButton(android.R.string.cancel,null).show();
                }).setNeutralButton(R.string.search_history_clear,(dialog,which) ->
                    new MaterialAlertDialogBuilder(this)
                            .setMessage(getString(R.string.search_history_clear_confirm,languageName(model.studyLanguage())))
                            .setPositiveButton(R.string.search_history_clear,(confirm,action) -> {
                                model.clearSearchHistory();
                                renderHomeCollections();
                            }).setNegativeButton(android.R.string.cancel,null).show())
                .setNegativeButton(android.R.string.cancel,null).show();
    }

    private void renderHomeRank() {
        LinearLayout row = findViewById(R.id.home_rank);
        var ranks = model.homeRanks.getValue();
        boolean show = ranks != null && model.screen() == Screen.SEARCH && model.query().trim().isEmpty();
        row.setVisibility(show ? View.VISIBLE : View.GONE);
        if (!show) return;
        row.removeAllViews();
        var card = editorialCard(row,R.color.editorial_surface);
        var content = new LinearLayout(this);
        content.setGravity(android.view.Gravity.CENTER_VERTICAL);
        int padding = getResources().getDimensionPixelSize(R.dimen.space_medium);
        content.setPadding(padding,padding,padding,padding);
        var labels = new LinearLayout(this);
        labels.setOrientation(LinearLayout.VERTICAL);
        content.addView(labels,new LinearLayout.LayoutParams(0,-2,1));
        addDetail(labels,getString(R.string.editorial_your_rank));
        addRankProgress(labels,ranks.general(),false);
        boolean narrow = getResources().getConfiguration().screenWidthDp < 360
                || getResources().getConfiguration().fontScale >= 1.4f;
        if (narrow) {
            content.setOrientation(LinearLayout.VERTICAL);
            labels.setLayoutParams(new LinearLayout.LayoutParams(-1,-2));
        }
        content.addView(editorialImage(EditorialArt.rank(false,ranks.general().index()),124,124));
        card.addView(content);
        card.setFocusable(true);
        card.setOnClickListener(v -> open(Screen.PROGRESS));
    }

    private String rankName(LearningRanks.Rank rank,int names) {
        return rank.index() < 0 ? getString(R.string.rank_multilingual_pending)
                : getResources().getStringArray(names)[rank.index()];
    }

    private String rankProgress(LearningRanks.Rank rank,int nextLevel) {
        return rank.remaining() == 0 ? getString(R.string.rank_maximum) : getString(nextLevel,rank.remaining());
    }

    private int dp(int value) {
        return value < 0 ? value : Math.round(value * getResources().getDisplayMetrics().density);
    }

    private android.graphics.drawable.GradientDrawable roundedSurface(int color,int radius) {
        var shape = new android.graphics.drawable.GradientDrawable();
        shape.setColor(getColor(color));
        shape.setCornerRadius(dp(radius));
        return shape;
    }

    private android.widget.ImageView editorialImage(int image,int width,int height) {
        var view = new android.widget.ImageView(this);
        view.setLayoutParams(new LinearLayout.LayoutParams(dp(width),dp(height)));
        view.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
        view.setImageResource(image);
        view.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return view;
    }

    private void addRankProgress(LinearLayout rows,LearningRanks.Rank rank,boolean multilingual) {
        var title = inflateArticleDetail(rows);
        title.setTextAppearance(R.style.PanelHeading);
        title.setTextSize(22);
        title.setAccessibilityHeading(true);
        title.setText(rankName(rank,multilingual ? R.array.multilingual_ranks : R.array.learning_ranks));
        rows.addView(title);
        var remaining = inflateArticleDetail(rows);
        remaining.setTypeface(remaining.getTypeface(),android.graphics.Typeface.BOLD);
        remaining.setText(rankProgress(rank,multilingual ? R.string.rank_more_multilingual : R.string.rank_more));
        rows.addView(remaining);
        var bar = new com.google.android.material.progressindicator.LinearProgressIndicator(this);
        bar.setTrackColor(getColor(R.color.editorial_divider));
        bar.setTrackThickness(dp(5));
        bar.setTrackCornerRadius(dp(2));
        bar.setMax(100);
        bar.setProgress(LearningRanks.percent(rank,multilingual));
        var params = new LinearLayout.LayoutParams(-1,-2);
        params.topMargin = dp(8);
        rows.addView(bar,params);
    }

    private int dictionaryLoadingLabel() {
        var stage = model.activation.getValue();
        if (stage == null) return R.string.dictionary_loading;
        return switch (stage) {
            case PREPARING -> R.string.dictionary_preparing;
            case VERIFYING -> R.string.dictionary_verifying;
            case ACTIVATING -> R.string.dictionary_activating;
            default -> R.string.dictionary_loading;
        };
    }

    private String searchPreview(DictionaryRepository.Hit hit) {
        var words = new java.util.LinkedHashSet<String>();
        if (model.reverse() && hit.translation() != null) words.add(hit.translation());
        words.addAll(hit.alternatives());
        if (words.isEmpty() && hit.translation() != null) words.add(hit.translation());
        return words.stream().map(word -> TranslationDisplay.answer(word,true,
                        LocalDictionaryRepository.isResearchProfile(this))).filter(word -> !word.trim().isEmpty())
                .distinct().limit(3).collect(java.util.stream.Collectors.joining(", "));
    }

    private void renderEntry(LinearLayout rows,FoundationViewModel.DictionaryView view) {
        renderEntry(rows,view,ArticleDisplay.selectedSense(view.entry(),model.selectedSense()),false);
    }

    private void renderEntry(LinearLayout rows,FoundationViewModel.DictionaryView view,
                             DictionaryRepository.Sense sense,boolean inStudy) {
        var entry = view.entry();
        var translations = ArticleDisplay.translations(sense,view.corpusVersion()!=null
                && view.corpusVersion().startsWith("research-"));
        var metadata = new java.util.ArrayList<>(entry.metadata());
        if (sense != null) metadata.addAll(sense.metadata());
        View hero = getLayoutInflater().inflate(R.layout.article_hero,rows,false);
        TextView word = hero.findViewById(R.id.article_word);
        applyHeading(word,R.style.EditorialWord);
        word.setText(TranslationDisplay.russian(entry.spelling()));
        TextView posTag = hero.findViewById(R.id.article_pos_tag);
        String pos = displayPart(sense != null && sense.pos() != null ? sense.pos() : entry.pos(),entry.language());
        posTag.setVisibility(pos.isEmpty() ? View.GONE : View.VISIBLE);
        posTag.setText(shortPartOfSpeech(pos));
        posTag.setContentDescription(pos);
        if (sense != null && model.masteryMode().shows(view.mastery() != null)) {
            addMasteryRing(hero.findViewById(R.id.article_word_line),
                    view.mastery() == null ? app.lexiflow.data.MasteryState.EMPTY : view.mastery());
        }
        var pronunciations = metadataValues(metadata,"ipa","pronunciation");
        if (!pronunciations.isEmpty()) addTranscriptions(hero.findViewById(R.id.article_ipa),pronunciations);
        TextView translation = hero.findViewById(R.id.article_translation);
        translation.setText(translations.isEmpty() ? getString(R.string.article_no_translation) : translations.get(0));
        TextView variants = hero.findViewById(R.id.article_variants);
        variants.setVisibility(translations.size() < 2 ? View.GONE : View.VISIBLE);
        if (translations.size() > 1) variants.setText(getString(R.string.article_variants,
                String.join(", ",translations.subList(1,translations.size()))));
        addPronunciation(hero.findViewById(R.id.article_word_line),entry.spelling(),entry.language());
        if (view.synthetic()) addDetail(hero.findViewById(R.id.article_hero_content),getString(R.string.dictionary_synthetic));
        rows.addView(hero);
        if (!inStudy || view.added()) {
            var add = addAction(rows,getString(view.added() ? R.string.word_in_vocabulary : R.string.add_word),
                    () -> model.addWord(view,sense));
            add.setEnabled(!view.added());
        }
        var definitions = metadataValues(metadata,"definition");
        if (!definitions.isEmpty()) addDetail(addBlock(rows,getString(R.string.article_definition)),
                String.join("\n\n",definitions));

        boolean research = view.corpusVersion()!=null && view.corpusVersion().startsWith("research-");
        var alternatives = entry.senses().stream().filter(other -> other != sense
                && !ArticleDisplay.translations(other,research).isEmpty()).collect(java.util.stream.Collectors.toList());
        if (!alternatives.isEmpty()) {
            expandable(rows,R.string.article_other_translations,content -> {
                for (var other : alternatives) {
                    String label = String.join(", ",ArticleDisplay.translations(other,research));
                    if (other.pos() != null) label = displayPart(other.pos(),entry.language())+" · "+label;
                    if (inStudy) addDetail(content,label);
                    else addOutlineAction(content,label,() -> model.select(entry.id(),other.id()));
                }
            });
        }

        articleExamples(rows,sense,metadata);
        var details = articleDetails(entry,sense,metadata);
        if (!details.isEmpty()) expandable(rows,R.string.article_more,content -> addDetail(content,String.join("\n\n",details)));
        var saved = view.personalEntry();
        if (saved != null) {
            var personal = addBlock(rows,getString(R.string.personal_translation_note));
            if (!saved.custom.isBlank()) addDetail(personal,saved.custom);
            if (!saved.note.isBlank()) addDetail(personal,saved.note);
            addTextAction(personal,R.string.personal_edit_details,() -> editSaved(saved));
        }
        var levels = metadataValues(metadata,"cefr");
        if (!levels.isEmpty()) {
            addDetail(rows,getString(R.string.article_level_label));
            addSectionHeading(rows,String.join(" · ",levels));
        }
        var credits = articleCredits(entry);
        if (!credits.isEmpty()) expandable(rows,R.string.article_sources,content -> addDetail(content,credits),true);
        if (sense != null) addAction(rows,getString(view.manualKnown() ? R.string.study_unmark_known : R.string.study_mark_known),
                () -> {
                    if (inStudy) model.toggleStudyKnown(view,sense);
                    else model.toggleManualKnown(view,sense);
                }).setEnabled(!inStudy || !model.markingStudyKnown());
    }

    private String shortPartOfSpeech(String part) {
        int[] full = {R.string.pos_noun,R.string.pos_verb,R.string.pos_adjective,R.string.pos_adverb,
                R.string.pos_pronoun,R.string.pos_preposition,R.string.pos_numeral,R.string.pos_interjection,
                R.string.pos_particle};
        int[] abbreviations = {R.string.short_noun,R.string.short_verb,R.string.short_adjective,R.string.short_adverb,
                R.string.short_pronoun,R.string.short_preposition,R.string.short_numeral,R.string.short_interjection,
                R.string.short_particle};
        for (int i = 0; i < full.length; i++) {
            if (getString(full[i]).equals(part)) return getString(abbreviations[i]);
        }
        return part;
    }

    private int masteryModeLabel(MasteryDisplay.Mode mode) {
        return switch (mode) {
            case OFF -> R.string.mastery_off;
            case PERSONAL -> R.string.mastery_personal;
            case ALL -> R.string.mastery_all;
        };
    }

    private void chooseMasteryMode() {
        var modes = MasteryDisplay.Mode.values();
        var labels = java.util.Arrays.stream(modes).map(mode -> getString(masteryModeLabel(mode))).toArray(String[]::new);
        new MaterialAlertDialogBuilder(this).setTitle(R.string.mastery_display)
                .setSingleChoiceItems(labels,model.masteryMode().ordinal(),(dialog,index) -> {
                    model.setMasteryMode(modes[index]);
                    dialog.dismiss();
                }).setNegativeButton(android.R.string.cancel,null).show();
    }

    private void addMasteryRing(LinearLayout row,app.lexiflow.data.MasteryState mastery) {
        if (mastery == null) return;
        int size = getResources().getDimensionPixelSize(R.dimen.mastery_ring_size);
        var params = new LinearLayout.LayoutParams(size,size);
        params.setMarginEnd(getResources().getDimensionPixelSize(R.dimen.space_small));
        row.addView(new MasteryRing(this,mastery),0,params);
    }

    private int appearanceLabel(Appearance appearance) {
        return switch (appearance) {
            case LIGHT -> R.string.appearance_light;
            case DARK -> R.string.appearance_dark;
            case SYSTEM -> R.string.appearance_system;
        };
    }

    private void chooseAppearance() {
        var modes = Appearance.values();
        var labels = java.util.Arrays.stream(modes).map(mode -> getString(appearanceLabel(mode))).toArray(String[]::new);
        new MaterialAlertDialogBuilder(this).setTitle(R.string.appearance_title)
                .setSingleChoiceItems(labels,Appearance.read(this).ordinal(),(dialog,index) -> {
                    dialog.dismiss();
                    modes[index].select(this);
                    renderDictionary();
                }).setNegativeButton(android.R.string.cancel,null).show();
    }

    private static java.util.Set<String> metadataValues(java.util.List<DictionaryRepository.Metadata> metadata,
                                                         String... kinds) {
        var values = new java.util.LinkedHashSet<String>();
        for (var item : metadata) {
            if (java.util.Arrays.asList(kinds).contains(item.kind()) && !item.value().trim().isEmpty()) values.add(item.value());
        }
        return values;
    }

    private void addTranscriptions(LinearLayout rows,java.util.Set<String> values) {
        String full = String.join(" · ",values);
        var label = inflateArticleDetail(rows);
        label.setText(R.string.article_pronunciations);
        rows.addView(label);
        var text = inflateArticleDetail(rows);
        text.setId(R.id.article_transcriptions);
        text.setTypeface(android.graphics.Typeface.create("sans-serif",android.graphics.Typeface.NORMAL));
        text.setTextIsSelectable(false);
        text.setText(full);
        text.setMaxLines(2);
        text.setEllipsize(android.text.TextUtils.TruncateAt.END);
        rows.addView(text);
        text.post(() -> {
            var layout = text.getLayout();
            if (layout == null || layout.getLineCount() == 0
                    || layout.getEllipsisCount(layout.getLineCount()-1) == 0) return;
            text.setTextColor(getColor(R.color.editorial_accent));
            text.setOnClickListener(v -> new MaterialAlertDialogBuilder(this).setTitle(R.string.article_pronunciations)
                    .setMessage(full).setPositiveButton(android.R.string.ok,null).show());
            ViewCompat.replaceAccessibilityAction(text,androidx.core.view.accessibility.AccessibilityNodeInfoCompat
                    .AccessibilityActionCompat.ACTION_CLICK,getString(R.string.article_show_pronunciations),null);
        });
    }

    private java.util.List<String> articleDetails(DictionaryRepository.Entry entry,DictionaryRepository.Sense sense,
                                                   java.util.List<DictionaryRepository.Metadata> metadata) {
        var details = new java.util.ArrayList<String>();
        if (!entry.forms().isEmpty()) {
            var forms = new java.util.LinkedHashSet<String>();
            for (var form : entry.forms()) forms.add(form.grammar() == null ? form.spelling()
                    : form.spelling()+" — "+localGrammar(form.grammar()));
            details.add(getString(R.string.word_forms)+"\n"+String.join("\n",forms));
        }
        details.addAll(metadataValues(metadata,"style","region","source_gloss","usage"));
        if (sense != null && sense.context() != null) details.add(sense.context().text());
        return details;
    }

    private void articleExamples(LinearLayout rows,DictionaryRepository.Sense sense,
                                 java.util.List<DictionaryRepository.Metadata> metadata) {
        var examples = new java.util.ArrayList<String[]>();
        if (sense != null) for (var example : sense.examples()) {
            examples.add(new String[]{example.body(),example.translation()});
        }
        for (String example : metadataValues(metadata,"usage_example")) examples.add(example.split("\n",2));
        if (examples.isEmpty()) return;
        addSectionHeading(rows,getString(R.string.article_usage));
        int visible = Math.min(2,examples.size());
        for (int i=0;i<visible;i++) appendExample(rows,examples.get(i));
        if (examples.size()>visible) expandable(rows,R.string.article_more_examples,content -> {
            for (int i=visible;i<examples.size();i++) appendExample(content,examples.get(i));
        });
    }

    private void appendExample(LinearLayout rows,String[] example) {
        var original = inflateArticleDetail(rows);
        var spacing = (LinearLayout.LayoutParams)original.getLayoutParams();
        spacing.topMargin = dp(6);
        spacing.bottomMargin = dp(2);
        original.setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodyLarge);
        original.setText(example[0]);
        rows.addView(original);
        if (example.length>1 && example[1]!=null && !example[1].isEmpty()) {
            addDetail(rows,TranslationDisplay.russian(example[1]));
        }
    }

    private void expandable(LinearLayout rows,int title,java.util.function.Consumer<LinearLayout> fill) {
        expandable(rows,title,fill,false);
    }

    private void expandable(LinearLayout rows,int title,java.util.function.Consumer<LinearLayout> fill,boolean quiet) {
        var stack = new LinearLayout(this);
        stack.setOrientation(LinearLayout.VERTICAL);
        if (quiet) rows.addView(stack,new LinearLayout.LayoutParams(-1,-2));
        else editorialCard(rows,R.color.editorial_surface).addView(stack);
        var content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setVisibility(View.GONE);
        int inset = dp(16);
        content.setPadding(inset,0,inset,inset);
        MaterialButton button = addAction(stack,R.layout.text_action_row,getString(title),() -> {});
        if (quiet) button.setTextColor(getColor(R.color.secondary_text));
        button.setPaddingRelative(inset,dp(8),inset,dp(8));
        button.setIconResource(R.drawable.ic_expand);
        button.setIconGravity(MaterialButton.ICON_GRAVITY_END);
        button.setOnClickListener(v -> {
            boolean expand = content.getVisibility()!=View.VISIBLE;
            content.setVisibility(expand ? View.VISIBLE : View.GONE);
            button.setIconResource(expand ? R.drawable.ic_collapse : R.drawable.ic_expand);
            button.setContentDescription(getString(expand ? R.string.collapse_section : R.string.expand_section,getString(title)));
            if (expand && content.getChildCount() == 0) fill.accept(content);
        });
        button.setContentDescription(getString(R.string.expand_section,getString(title)));
        stack.addView(content);
    }

    private String articleCredits(DictionaryRepository.Entry entry) {
        var credits = new java.util.LinkedHashSet<String>();
        credits.add(entry.attribution());
        for (var item : entry.metadata()) credits.add(item.attribution());
        for (var form : entry.forms()) credits.add(form.attribution());
        for (var sense : entry.senses()) {
            credits.add(sense.attribution());
            for (var item : sense.metadata()) credits.add(item.attribution());
            for (var example : sense.examples()) credits.add(example.attribution());
            if (sense.context() != null) credits.add(sense.context().attribution());
        }
        credits.remove(null);
        credits.remove("");
        return String.join("\n\n",credits);
    }

    private String localPartOfSpeech(String pos) {
        if (pos == null) return "";
        return switch (pos) {
            case "n", "noun" -> getString(R.string.pos_noun);
            case "v", "verb" -> getString(R.string.pos_verb);
            case "adj", "adjective" -> getString(R.string.pos_adjective);
            case "adv", "adverb" -> getString(R.string.pos_adverb);
            case "numeral", "num" -> getString(R.string.pos_numeral);
            case "pronoun", "pron" -> getString(R.string.pos_pronoun);
            case "conjunction", "conj" -> getString(R.string.pos_conjunction);
            case "determiner", "det" -> getString(R.string.pos_determiner);
            case "interjection", "intj" -> getString(R.string.pos_interjection);
            case "particle" -> getString(R.string.pos_particle);
            case "preposition", "prep" -> getString(R.string.pos_preposition);
            case "postposition" -> getString(R.string.pos_postposition);
            case "phrase", "phraseologicalUnit" -> getString(R.string.pos_phrase);
            case "proverb" -> getString(R.string.pos_proverb);
            default -> "";
        };
    }

    private String displayPart(String pos,String language) {
        if (pos == null) return "";
        if ("en".equals(language) || "ru".equals(language)) return localPartOfSpeech(pos);
        return java.util.Arrays.stream(pos.split(", ")).map(part -> {
            String local = localPartOfSpeech(part);
            return local.isEmpty() ? part : local;
        }).collect(java.util.stream.Collectors.joining(", "));
    }

    private void addPronunciation(LinearLayout line,String spelling,String language) {
        if (!app.lexiflow.data.StudyLanguages.SUPPORTED.contains(language)) return;
        if (pronunciation == null) pronunciation = new OfflinePronunciation(this,() -> {});
        View icon = getLayoutInflater().inflate(R.layout.pronunciation_icon,line,false);
        icon.setContentDescription(getString(R.string.pronounce_spelling,spelling));
        icon.setOnClickListener(v -> {
            if (!pronunciation.available(language)) {
                Toast.makeText(this,R.string.pronunciation_unavailable,Toast.LENGTH_SHORT).show();
            } else if (!pronunciation.speak(spelling,language)) {
                Toast.makeText(this,R.string.pronunciation_error,Toast.LENGTH_SHORT).show();
            }
        });
        line.addView(icon);
    }

    private void addTextAction(LinearLayout rows,int label,Runnable action) {
        addAction(rows,R.layout.text_action_row,getString(label),action);
    }

    private TextView inflateArticleDetail(LinearLayout rows) {
        return (TextView)getLayoutInflater().inflate(R.layout.article_detail,rows,false);
    }

    private String localGrammar(String value) {
        return switch (value) {
            case "Past" -> getString(R.string.grammar_past);
            case "Past participle" -> getString(R.string.grammar_past_participle);
            case "Present participle" -> getString(R.string.grammar_present_participle);
            case "Gerund" -> getString(R.string.grammar_gerund);
            case "Third-person singular" -> getString(R.string.grammar_third_person_singular);
            case "Plural" -> getString(R.string.grammar_plural);
            case "Comparative" -> getString(R.string.grammar_comparative);
            case "Superlative" -> getString(R.string.grammar_superlative);
            default -> value;
        };
    }

    private void renderPersonal() {
        Screen screen = model.screen();
        if (screen == Screen.SEARCH || screen == Screen.ENTRY || screen == Screen.SETTINGS) return;
        LinearLayout rows = findViewById(R.id.results);
        rows.removeAllViews();
        findViewById(R.id.study_next).setVisibility(View.GONE);
        if (screen == Screen.PROFILE) {
            renderProfile(rows);
            return;
        }
        if (screen == Screen.TEACHER) {
            renderTeacher(rows);
            return;
        }
        if (screen == Screen.ASSIGNMENTS) {
            renderMyAssignments(rows);
            return;
        }
        if (screen == Screen.ABOUT) {
            rows.addView(editorialImage(R.drawable.lf_art_world_books,-1,96));
            addDetail(rows,getString(R.string.research_corpus_notice));
            if (isMultilingualPilot()) addDetail(rows,getString(R.string.dictionary_pilot_details));
            if (model.edition() == AppEdition.DEMO) addDetail(rows,getString(R.string.demo_edition_description));
            return;
        }
        if (screen == Screen.GUIDES) {
            renderGuides(rows);
            return;
        }
        if (screen == Screen.CURATED) {
            renderCurated(rows);
            return;
        }
        if (screen == Screen.STUDY_PREP) {
            renderPreparation(rows);
            return;
        }
        if (screen == Screen.FLASHCARDS) {
            findViewById(R.id.screen_panel).setVisibility(View.GONE);
            renderFlashcards(rows);
            return;
        }
        if (screen == Screen.STUDY) {
            findViewById(R.id.screen_panel).setVisibility(View.GONE);
            renderQuiz(rows);
            return;
        }
        var state = model.personalView.getValue();
        if (state == null || state.screen() != screen || state.collection() != model.collection()) return;
        TextView heading = findViewById(R.id.panel_title);
        TextView body = findViewById(R.id.body);
        heading.setText(screen.heading);
        body.setText(screen.body);
        switch (screen) {
            case VOCABULARY -> {
                findViewById(R.id.screen_panel).setVisibility(state.savedCount()==0 ? View.VISIBLE : View.GONE);
                if (state.savedCount() > 0) {
                    var filters = new com.google.android.material.tabs.TabLayout(this);
                    int[] labels = {R.string.guides_all,R.string.editorial_learning_filter,R.string.editorial_learned_filter};
                    for (int i=0;i<labels.length;i++) {
                        filters.addTab(filters.newTab().setText(labels[i]),model.savedMasteryFilter() == i);
                    }
                    rows.addView(filters);
                    filters.addOnTabSelectedListener(new com.google.android.material.tabs.TabLayout.OnTabSelectedListener() {
                        @Override public void onTabReselected(com.google.android.material.tabs.TabLayout.Tab tab) {}
                        @Override public void onTabUnselected(com.google.android.material.tabs.TabLayout.Tab tab) {}
                        @Override public void onTabSelected(com.google.android.material.tabs.TabLayout.Tab tab) {
                            model.setSavedMasteryFilter(tab.getPosition());
                        }
                    });
                    if (state.rowCount() == 0) {
                        if (!state.savedQuery().isBlank()) addDetail(rows,getString(R.string.no_saved_matches));
                        else if (state.notesOnly()) addDetail(rows,getString(R.string.no_saved_notes));
                        else if (model.savedMasteryFilter() == 2) addDetail(rows,getString(R.string.no_learned_words));
                    }
                } else addAction(rows,getString(R.string.study_find_word),() -> open(Screen.SEARCH));
                addPageControls(rows,state);
                if (!state.saved().isEmpty()) rows.addView(new View(this),new LinearLayout.LayoutParams(-1,dp(12)));
                for (var item : state.saved()) {
                    String language = state.sourceLanguages().get(item.entryId);
                    View row = wordRow(rows,item.spelling,savedTranslation(item),language,
                            () -> {
                                if (model.directStudy()) openSavedFromList(item);
                                else savedMenu(item,state);
                            });
                    if (model.directStudy()) addSavedMenu(row.findViewById(R.id.result_line),item.spelling,
                            () -> savedMenu(item,state));
                    row.setTag(item.id);
                    addMasteryRing(row.findViewById(R.id.result_line),state.mastery().get(item.id));
                }
            }
            case COLLECTIONS -> {
                findViewById(R.id.screen_panel).setVisibility(View.GONE);
                boolean list = state.collection() == 0;
                findViewById(R.id.title).setVisibility(list ? View.VISIBLE : View.GONE);
                if (list) {
                    var tabs = new com.google.android.material.tabs.TabLayout(this);
                    tabs.setBackground(roundedSurface(R.color.editorial_surface,16));
                    tabs.setTabMode(com.google.android.material.tabs.TabLayout.MODE_FIXED);
                    tabs.addTab(tabs.newTab().setText(R.string.editorial_personal_decks),!model.editorialDecks());
                    tabs.addTab(tabs.newTab().setText(R.string.editorial_editor_decks),model.editorialDecks());
                    rows.addView(tabs);
                    tabs.addOnTabSelectedListener(new com.google.android.material.tabs.TabLayout.OnTabSelectedListener() {
                        @Override public void onTabReselected(com.google.android.material.tabs.TabLayout.Tab tab) {}
                        @Override public void onTabUnselected(com.google.android.material.tabs.TabLayout.Tab tab) {}
                        @Override public void onTabSelected(com.google.android.material.tabs.TabLayout.Tab tab) {
                            model.showEditorialDecks(tab.getPosition() == 1);
                            renderPersonal();
                        }
                    });
                    if (model.editorialDecks()) {
                        var topics = currentCuratedTopics();
                        if (topics.isEmpty()) addDetail(rows,getString(model.curatedCollections.getValue() == null
                                ? R.string.curated_loading : R.string.curated_unavailable));
                        for (var topic : topics) addCuratedRow(rows,topic);
                    } else {
                        if (state.collections().isEmpty()) addDetail(rows,getString(R.string.no_collections_body));
                        addAction(rows,getString(R.string.create_collection),() -> collectionName(null));
                        for (var collection : state.collections()) {
                            int count = state.collectionCounts().getOrDefault(collection.id,0);
                            navigationRow(rows,R.drawable.ic_folder,collection.name,getString(R.string.collection_words,count),
                                    false,() -> { model.selectCollection(collection.id); renderPersonal(); });
                        }
                    }
                } else {
                    for (var collection : state.collections()) {
                        if (collection.id == state.collection()) renderCollection(rows,collection,state);
                    }
                }
            }
            case REVIEW -> renderLearning(rows,state);
            case PROGRESS -> renderProgress(rows,heading,body,state);
            default -> { }
        }
        if (restoredPersonalScroll != null && (screen == Screen.VOCABULARY || screen == Screen.COLLECTIONS)) {
            ScrollView scroll = findViewById(R.id.scroll);
            int position = restoredPersonalScroll;
            restoredPersonalScroll = null;
            scroll.post(() -> {
                if (model.screen() == screen) scroll.scrollTo(0,position);
            });
        }
    }

    private void addCuratedRow(LinearLayout rows,CuratedCollections.Collection topic) {
        illustratedRow(rows,EditorialArt.collection(topic.title()),getString(topic.title()),
                 wordCount(topic.words().size()),() -> {
                    if (model.screen() == Screen.SEARCH) {
                        model.setCollection(0);
                        model.open(Screen.COLLECTIONS);
                    }
                    model.openCurated(topic.title());
                    render();
                });
    }

    private void renderCurated(LinearLayout rows) {
        if (model.curatedCollections.getValue() == null) return;
        var selected = currentCuratedTopics().stream().filter(topic -> topic.title() == model.curatedTopic())
                .findFirst().orElse(null);
        if (selected == null) {
            addDetail(rows,getString(R.string.curated_unavailable));
            return;
        }
        findViewById(R.id.title).setVisibility(View.GONE);
        var title = new TextView(this);
        applyHeading(title,R.style.EditorialPageHeading);
        title.setText(selected.title());
        title.setAccessibilityHeading(true);
        rows.addView(title);
        addDetail(rows,getString(R.string.editorial_deck_brand)+" · "+languageName(selected.language())
                +" · "+wordCount(selected.words().size()));
        addAction(rows,getString(R.string.editorial_deck_study),() -> model.practiceCurated(selected));
        addOutlineAction(rows,getString(R.string.curated_copy),() -> model.copyCurated(selected,getString(selected.title())))
                .setGravity(android.view.Gravity.CENTER);
        for (var word : selected.words()) {
            wordRow(rows,word.entry().spelling(),String.join(", ",ArticleDisplay.translations(word.sense(),true)),
                    word.entry().language(),() -> {
                        model.openSaved(word.entry().id(),word.sense().id());
                        render();
                    });
        }
    }

    private void openGuide(int title) {
        model.selectGuide(title);
        if (model.screen() != Screen.GUIDES) open(Screen.GUIDES);
        else {
            ((ScrollView)findViewById(R.id.scroll)).scrollTo(0,0);
            renderPersonal();
        }
    }

    private void renderGuides(LinearLayout rows) {
        int selected = model.selectedGuide();
        if (selected != 0) {
            for (var article : LearningGuides.ALL) if (article.title() == selected) {
                findViewById(R.id.title).setVisibility(View.GONE);
                var header = metricRow(rows);
                header.setGravity(android.view.Gravity.CENTER_VERTICAL);
                var heading = new TextView(this);
                applyHeading(heading,R.style.EditorialPageHeading);
                heading.setText(article.title());
                heading.setAccessibilityHeading(true);
                header.addView(heading,new LinearLayout.LayoutParams(0,-2,1));
                String key = getResources().getResourceEntryName(article.title());
                boolean bookmarked = model.guideBookmarked(key);
                var bookmark = new androidx.appcompat.widget.AppCompatImageButton(this);
                bookmark.setBackgroundResource(android.R.drawable.list_selector_background);
                bookmark.setImageResource(bookmarked ? R.drawable.ic_bookmark_filled : R.drawable.ic_bookmark_outline);
                bookmark.setColorFilter(getColor(R.color.editorial_accent));
                bookmark.setContentDescription(getString(bookmarked ? R.string.editorial_remove_bookmark
                        : R.string.editorial_bookmark));
                bookmark.setOnClickListener(v -> {
                    model.toggleGuideBookmark(key);
                    bookmark.setImageResource(model.guideBookmarked(key)
                            ? R.drawable.ic_bookmark_filled : R.drawable.ic_bookmark_outline);
                    bookmark.setContentDescription(getString(model.guideBookmarked(key)
                            ? R.string.editorial_remove_bookmark : R.string.editorial_bookmark));
                });
                header.addView(bookmark,new LinearLayout.LayoutParams(dp(48),dp(48)));
                rows.addView(editorialImage(EditorialArt.guide(article.title()),-1,144));
                var body = inflateArticleDetail(rows);
                body.setText(article.body());
                body.setTextSize(17);
                body.setLineSpacing(dp(4),1f);
                rows.addView(body);
                addOutlineAction(rows,getString(R.string.home_all_articles),() -> {
                    guideCategory = 0;
                    openGuide(0);
                });
                return;
            }
        }
        var title = (TextView)findViewById(R.id.title);
        title.setVisibility(View.VISIBLE);
        title.setText(R.string.guides_title);
        String[] labels = {getString(R.string.guides_all),getString(R.string.editorial_recommendations),getString(R.string.guides_languages)};
        addOutlineAction(rows,labels[guideCategory],() -> new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.guides_category).setSingleChoiceItems(labels,guideCategory,(dialog,which) -> {
                    dialog.dismiss();
                    guideCategory = which;
                    renderPersonal();
                }).setNegativeButton(android.R.string.cancel,null).show());
        if (guideCategory == 2) {
            var languages = java.util.List.copyOf(app.lexiflow.data.StudyLanguages.SUPPORTED);
            var names = new String[languages.size()+1];
            names[0] = getString(R.string.progress_all_languages);
            for (int i=0;i<languages.size();i++) names[i+1] = languageName(languages.get(i));
            int current = guideLanguage == null ? 0 : languages.indexOf(guideLanguage)+1;
            addOutlineAction(rows,names[current],() -> new MaterialAlertDialogBuilder(this)
                    .setTitle(R.string.guides_languages).setSingleChoiceItems(names,current,(dialog,which) -> {
                        guideLanguage = which == 0 ? null : languages.get(which-1);
                        dialog.dismiss();
                        renderPersonal();
                    }).setNegativeButton(android.R.string.cancel,null).show());
        }
        for (var article : LearningGuides.ALL) {
            if (guideCategory == 1 && !article.available(model.studyLanguage())) continue;
            if (guideCategory == 2 && (article.category() != LearningGuides.Category.LANGUAGES
                    || guideLanguage != null && !article.available(guideLanguage))) continue;
            String key = getResources().getResourceEntryName(article.title());
            String caption = article.language() == null ? "" : languageName(article.language());
            if (model.guideBookmarked(key)) caption = caption.isEmpty() ? getString(R.string.editorial_bookmarked)
                    : caption+" · "+getString(R.string.editorial_bookmarked);
            illustratedRow(rows,EditorialArt.guide(article.title()),getString(article.title()),caption,
                    () -> openGuide(article.title()));
        }
    }

    private void vocabularyDisplay() {
        var state = model.personalView.getValue();
        if (state == null || state.screen()!=Screen.VOCABULARY) return;
        String[] options = {getString(state.alphabetical() ? R.string.sort_by_recent : R.string.sort_by_spelling),
                getString(state.notesOnly() ? R.string.show_all_saved : R.string.show_saved_notes)};
        new MaterialAlertDialogBuilder(this).setTitle(R.string.saved_filters).setItems(options,(dialog,choice) -> {
            if (choice == 0) model.toggleSavedOrder();
            else model.toggleNotesFilter();
        }).show();
    }

    private View wordRow(LinearLayout rows,String spelling,String preview,String language,Runnable open) {
        View row = getLayoutInflater().inflate(R.layout.search_result,rows,false);
        ((TextView)row.findViewById(R.id.result_word)).setText(TranslationDisplay.russian(spelling));
        TextView translation = row.findViewById(R.id.result_translation);
        translation.setVisibility(preview.isEmpty() ? View.GONE : View.VISIBLE);
        translation.setText(preview);
        addPronunciation(row.findViewById(R.id.result_line),spelling,language);
        row.setOnClickListener(view -> open.run());
        rows.addView(row);
        return row;
    }

    private String savedTranslation(PersonalDatabase.Saved item) {
        return item.custom.isEmpty() ? TranslationDisplay.answer(item.answer,true,
                LocalDictionaryRepository.isResearchProfile(this)).replace(" · ",", ") : item.custom;
    }

    private void addSavedMenu(LinearLayout line,String spelling,Runnable action) {
        var menu = new androidx.appcompat.widget.AppCompatImageButton(this,null,
                androidx.appcompat.R.attr.borderlessButtonStyle);
        menu.setImageResource(R.drawable.ic_more);
        menu.setImageTintList(android.content.res.ColorStateList.valueOf(getColor(R.color.editorial_accent)));
        menu.setContentDescription(getString(R.string.editorial_word_actions,spelling));
        menu.setOnClickListener(v -> action.run());
        line.addView(menu,new LinearLayout.LayoutParams(dp(48),dp(48)));
    }

    private View navigationRow(LinearLayout rows,int icon,CharSequence title,CharSequence detail,
                               boolean primary,Runnable action) {
        var row = (com.google.android.material.card.MaterialCardView)getLayoutInflater()
                .inflate(R.layout.navigation_row,rows,false);
        TextView titleView = row.findViewById(R.id.row_title);
        TextView detailView = row.findViewById(R.id.row_detail);
        android.widget.ImageView leading = row.findViewById(R.id.row_icon);
        android.widget.ImageView chevron = row.findViewById(R.id.row_chevron);
        titleView.setText(title);
        detailView.setText(detail);
        detailView.setVisibility(detail.length()==0 ? View.GONE : View.VISIBLE);
        leading.setImageResource(icon);
        chevron.setVisibility(action==null ? View.INVISIBLE : View.VISIBLE);
        if (primary) {
            row.setCardBackgroundColor(getColor(R.color.burgundy));
            int onBurgundy = getColor(R.color.on_burgundy);
            titleView.setTextColor(onBurgundy);
            detailView.setTextColor(onBurgundy);
            leading.setColorFilter(onBurgundy);
            chevron.setColorFilter(onBurgundy);
        }
        if (action!=null) {
            row.setOnClickListener(v -> action.run());
            row.setFocusable(true);
        }
        rows.addView(row);
        return row;
    }

    private void illustratedRow(LinearLayout rows,int art,String title,String caption,Runnable action) {
        var card = editorialCard(rows,R.color.paper);
        var layout = new LinearLayout(this);
        layout.setGravity(android.view.Gravity.CENTER_VERTICAL);
        layout.setPadding(dp(12),dp(10),dp(14),dp(10));
        boolean tablet = getResources().getConfiguration().smallestScreenWidthDp >= 600;
        layout.addView(editorialImage(art,tablet ? 112 : 76,tablet ? 88 : 70));
        var text = new LinearLayout(this);
        text.setOrientation(LinearLayout.VERTICAL);
        text.setPaddingRelative(dp(12),0,0,0);
        layout.addView(text,new LinearLayout.LayoutParams(0,-2,1));
        addSectionHeading(text,title);
        if (!caption.isEmpty()) {
            var detail = addDetail(text,caption);
            if (action != null) {
                detail.setTextIsSelectable(false);
                detail.setClickable(false);
                detail.setFocusable(false);
            }
        }
        card.addView(layout);
        if (action != null) {
            card.setOnClickListener(v -> action.run());
            card.setFocusable(true);
        }
    }

    private com.google.android.material.card.MaterialCardView editorialCard(LinearLayout rows,int color) {
        var card = new com.google.android.material.card.MaterialCardView(this);
        card.setRadius(dp(20));
        card.setCardElevation(0f);
        card.setCardBackgroundColor(getColor(color));
        card.setStrokeColor(getColor(R.color.editorial_divider));
        card.setStrokeWidth(dp(1));
        var params = new LinearLayout.LayoutParams(-1,-2);
        params.setMargins(0,dp(12),0,dp(4));
        rows.addView(card,params);
        return card;
    }

    private String wordCount(int count) {
        return getResources().getQuantityString(R.plurals.editorial_word_count,count,count);
    }

    private void renderProfile(LinearLayout rows) {
        if (model.edition() == AppEdition.DEMO) {
            int mode = model.demoTeacher() ? R.string.demo_mode_teacher
                    : model.studySettings().premium() ? R.string.demo_mode_student : R.string.demo_mode_free;
            navigationRow(rows,R.drawable.ic_rank_book,getString(mode),languageName(model.studyLanguage()),true,null);
            var profile = addBlock(rows,getString(R.string.editorial_premium));
            profile.addView(editorialImage(R.drawable.lf_art_premium,-1,88));
            addDetail(profile,getString(R.string.study_tier_summary));
            addOutlineAction(profile,getString(R.string.demo_change_mode),this::chooseDemoEdition);
            if (model.demoTeacher()) addOutlineAction(profile,getString(R.string.teacher_cabinet),() -> open(Screen.TEACHER));
        } else if (model.edition() == AppEdition.GUEST) {
            renderGuestProfile(rows);
        } else {
            navigationRow(rows,R.drawable.ic_rank_book,getString(R.string.profile),languageName(model.studyLanguage()),true,null);
        }
        addSectionHeading(rows,getString(R.string.editorial_my_library));
        navigationRow(rows,R.drawable.ic_progress,getString(R.string.profile_statistics),"",false,() -> open(Screen.PROGRESS))
                .setId(R.id.profile_statistics);
        navigationRow(rows,R.drawable.ic_vocabulary,getString(R.string.vocabulary),"",false,() -> open(Screen.VOCABULARY))
                .setId(R.id.profile_vocabulary);
        navigationRow(rows,R.drawable.ic_folder,getString(R.string.collections),"",false,() -> openCollection(0))
                .setId(R.id.profile_collections);
        navigationRow(rows,R.drawable.ic_vocabulary,getString(R.string.editorial_assignments),"",false,
                () -> open(Screen.ASSIGNMENTS));
        addSectionHeading(rows,getString(R.string.editorial_application));
        navigationRow(rows,R.drawable.ic_settings,getString(R.string.settings),"",false,() -> open(Screen.SETTINGS))
                .setId(R.id.profile_settings);
        navigationRow(rows,R.drawable.ic_rank_book,getString(R.string.editorial_about),"",false,() -> open(Screen.ABOUT));
        navigationRow(rows,R.drawable.ic_rank_book,getString(R.string.editorial_telegram),"",false,
                () -> openGuestTelegram("https://t.me/Lexiflowapp_bot"));
    }

    private void renderGuestProfile(LinearLayout rows) {
        var guest = model.guestAccount();
        var state = guest.state.getValue();
        var account = state.account();
        int tier = account == null ? R.string.editorial_guest_free
                : guest.premium() ? R.string.guest_premium : R.string.guest_account_free;
        navigationRow(rows,R.drawable.ic_rank_book,account == null ? getString(R.string.guest_edition_title) : account.name(),
                languageName(model.studyLanguage())+" · "+getString(tier),true,null);
        var profile = addBlock(rows,getString(R.string.guest_profile_account));
        if (account == null) addDetail(profile,getString(R.string.editorial_guest_free));
        if (!guest.configured()) {
            addDetail(profile,getString(R.string.guest_unconfigured));
            renderGuestSubscription(rows,guest,account);
            return;
        }
        if (state.message() != 0) addDetail(profile,getString(state.message()));
        if (account != null) {
            addDetail(profile,account.name());
            addDetail(profile,getString(R.string.guest_telegram_connected));
            addDetail(profile,getString("teacher".equals(account.role()) ? R.string.guest_teacher : R.string.guest_student));
            addDetail(profile,getString(account.premiumNow()
                    ? (account.demoPayment() ? R.string.guest_test_premium : R.string.guest_premium)
                    : R.string.guest_account_free));
        }
        if (state.busy()) {
            addDetail(profile,getString(R.string.guest_request_in_progress));
            renderGuestSubscription(rows,guest,account);
            return;
        }
        if (guest.bot() != null) {
            addOutlineAction(profile,getString(account == null ? R.string.guest_register_telegram
                    : R.string.guest_open_telegram),() -> openGuestTelegram(guest.bot()));
        }
        if (state.savedSession()) {
            addOutlineAction(profile,getString(R.string.guest_refresh),guest::refresh);
            addTextAction(profile,R.string.guest_logout,() -> new MaterialAlertDialogBuilder(this)
                    .setMessage(R.string.guest_logout_confirm).setNegativeButton(android.R.string.cancel,null)
                    .setPositiveButton(R.string.guest_logout,(dialog,which) -> guest.logout()).show());
        } else {
            addAction(profile,getString(R.string.guest_enter_code),this::guestCodeDialog);
        }
        if (guest.teacher()) addOutlineAction(profile,getString(R.string.teacher_cabinet),() -> open(Screen.TEACHER));
        renderGuestSubscription(rows,guest,account);
    }

    private void renderGuestSubscription(LinearLayout rows,GuestAccount guest,GuestApi.Account account) {
        if (account != null && account.premiumNow()) {
            var subscription = addBlock(rows,getString(R.string.guest_subscription));
            addDetail(subscription,getString(account.demoPayment() ? R.string.guest_test_premium : R.string.guest_premium));
            if (account.validUntil() != null) {
                var format = java.time.format.DateTimeFormatter.ofLocalizedDateTime(java.time.format.FormatStyle.MEDIUM)
                        .withLocale(interfaceLocale()).withZone(java.time.ZoneId.systemDefault());
                addDetail(subscription,getString(R.string.guest_premium_until,format.format(account.validUntil())));
            }
            return;
        }
        var offer = addBlock(rows,getString(R.string.guest_premium_offer_heading));
        TextView heading = (TextView)offer.getChildAt(0);
        heading.setGravity(android.view.Gravity.CENTER);
        offer.addView(editorialImage(R.drawable.lf_art_premium,-1,88),0);
        for (int line : new int[]{R.string.guest_premium_offer_plan,R.string.guest_premium_offer_body,
                R.string.guest_premium_offer_teacher}) {
            addDetail(offer,getString(line)).setGravity(android.view.Gravity.CENTER);
        }
        if (guest.configured() && guest.bot() != null) {
            addOutlineAction(offer,getString(R.string.guest_premium_try),() -> openGuestTelegram(guest.bot()))
                    .setGravity(android.view.Gravity.CENTER);
        }
    }

    private void renderMyAssignments(LinearLayout rows) {
        var guest = model.guestAccount();
        if (guest == null) {
            addDetail(rows,getString(R.string.editorial_demo_assignment_info));
            if (model.demoTeacher()) addAction(rows,getString(R.string.teacher_cabinet),() -> open(Screen.TEACHER));
            return;
        }
        if (guest.student()) {
            var state = guest.state.getValue();
            if (state.message() != 0) addDetail(rows,getString(state.message()));
            if (state.busy()) {
                addDetail(rows,getString(R.string.guest_request_in_progress));
                return;
            }
            if (state.links().isEmpty()) addDetail(rows,getString(R.string.editorial_teacher_invite));
            if (state.assignments().isEmpty()) rows.addView(editorialImage(R.drawable.lf_motif_signpost,-1,84));
            addOutlineAction(rows,getString(R.string.guest_refresh),guest::refresh);
            renderGuestAssignments(rows,guest,state,false);
        } else if (guest.teacher()) {
            addAction(rows,getString(R.string.teacher_cabinet),() -> open(Screen.TEACHER));
        } else {
            addDetail(rows,getString(R.string.editorial_assign_connect));
            if (guest.configured()) addAction(rows,getString(R.string.guest_enter_code),this::guestCodeDialog);
            if (guest.bot() != null) addOutlineAction(rows,getString(R.string.guest_register_telegram),
                    () -> openGuestTelegram(guest.bot()));
        }
    }

    private void openGuestTelegram(String url) {
        try {
            startActivity(new android.content.Intent(android.content.Intent.ACTION_VIEW,android.net.Uri.parse(url)));
        } catch (android.content.ActivityNotFoundException unavailable) {
            Toast.makeText(this,R.string.guest_telegram_unavailable,Toast.LENGTH_SHORT).show();
        }
    }

    private void guestCodeDialog() {
        var code = new EditText(this);
        code.setSingleLine(true);
        code.setSaveEnabled(false);
        code.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        code.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        var dialog = new MaterialAlertDialogBuilder(this).setTitle(R.string.guest_enter_code)
                .setView(code).setMessage(R.string.guest_code_description)
                .setPositiveButton(R.string.guest_connect,null).setNegativeButton(android.R.string.cancel,null).create();
        dialog.setOnShowListener(ignored -> {
            dialog.getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
                String value = code.getText().toString().trim();
                if (!GuestApi.validCode(value)) {
                    code.setError(getString(R.string.guest_invalid_code));
                    return;
                }
                code.getText().clear();
                model.guestAccount().exchange(value);
                dialog.dismiss();
            });
        });
        dialog.show();
    }

    private void renderTeacher(LinearLayout rows) {
        if (model.demoTeacher()) {
            var student = new GuestApi.Link("demo",getString(R.string.demo_teacher_student));
            var block = addBlock(rows,student.name());
            addDetail(block,getString(R.string.demo_teacher_notice));
            addOutlineAction(block,getString(R.string.guest_assign_collection),() -> chooseTeacherCollection(student));
            var assignments = model.demoAssignments.getValue();
            if (assignments.isEmpty()) addDetail(block,getString(R.string.guest_no_assignments));
            for (var assignment : assignments) renderAssignment(rows,assignment,true,true,null);
            return;
        }
        var guest = model.guestAccount();
        if (guest == null) return;
        var state = guest.state.getValue();
        if (state.message() != 0) addDetail(rows,getString(state.message()));
        if (state.busy()) {
            addDetail(rows,getString(R.string.guest_request_in_progress));
            return;
        }
        addOutlineAction(rows,getString(R.string.guest_refresh),guest::refresh);
        if (guest.teacher()) {
            addDetail(rows,getString(R.string.editorial_teacher_totals,state.links().size(),state.assignments().size()));
            renderGuestAssignments(rows,guest,state,true);
        }
        else addDetail(rows,getString(R.string.guest_teacher_premium_required));
    }

    private void renderGuestAssignments(LinearLayout rows,GuestAccount guest,GuestAccount.State state,boolean teacher) {
        var lesson = addBlock(rows,getString(R.string.guest_assignments));
        if (!teacher && state.links().isEmpty()) {
            addOutlineAction(lesson,getString(R.string.guest_invite),guest::invite);
        }
        if (teacher && state.links().isEmpty()) addDetail(lesson,getString(R.string.guest_no_students));
        for (var link : state.links()) {
            addDetail(lesson,link.name());
            if (teacher) addOutlineAction(lesson,getString(R.string.guest_assign_collection),() -> chooseTeacherCollection(link));
            addTextAction(lesson,R.string.guest_revoke_link,() -> new MaterialAlertDialogBuilder(this)
                    .setMessage(R.string.guest_revoke_confirm).setNegativeButton(android.R.string.cancel,null)
                    .setPositiveButton(R.string.guest_revoke_link,(dialog,which) -> guest.revoke(link.id())).show());
        }
        if (state.assignments().isEmpty()) addDetail(lesson,getString(R.string.guest_no_assignments));
        if (state.unavailable() > 0) addDetail(lesson,getString(R.string.guest_assignment_incompatible,state.unavailable()));
        for (var assignment : state.assignments()) {
            String peer = state.links().stream().filter(link -> link.id().equals(assignment.linkId()))
                    .map(GuestApi.Link::name).findFirst().orElse(null);
            renderAssignment(rows,assignment,teacher,false,peer);
        }
    }

    private void renderAssignment(LinearLayout rows,GuestApi.Assignment assignment,boolean teacher,boolean demo,String peer) {
        var detail = addBlock(rows,assignment.title());
        if (peer != null) addDetail(detail,getString(teacher ? R.string.guest_assignment_student
                : R.string.guest_assignment_teacher,peer));
        addDetail(detail,getString(R.string.guest_assignment_language,languageName(assignment.language())));
        addDetail(detail,assignment.mastered() == null
                ? getString(R.string.editorial_assignment_waiting,assignment.words().size())
                : getString(R.string.guest_assignment_progress,assignment.mastered(),assignment.words().size()));
        if (assignment.mastered() != null && !assignment.words().isEmpty()) {
            var progress = new com.google.android.material.progressindicator.LinearProgressIndicator(this);
            progress.setMax(assignment.words().size());
            progress.setProgress(assignment.mastered());
            progress.setContentDescription(getString(R.string.guest_assignment_progress,
                    assignment.mastered(),assignment.words().size()));
            detail.addView(progress,new LinearLayout.LayoutParams(-1,-2));
        }
        addOutlineAction(detail,getString(R.string.guest_assignment_words),() -> model.previewAssignment(assignment));
        if (!teacher || demo) {
            addOutlineAction(detail,getString(demo ? R.string.demo_teacher_practice : R.string.guest_assignment_practice),
                    () -> model.practiceAssignment(assignment));
            addTextAction(detail,demo ? R.string.demo_teacher_progress : R.string.guest_sync_progress,
                    () -> model.syncAssignment(assignment));
            if (!demo) addTextAction(detail,R.string.curated_copy,() -> model.copyAssignment(assignment));
        }
        if (teacher) {
            addTextAction(detail,R.string.guest_revoke_assignment,() -> new MaterialAlertDialogBuilder(this)
                    .setMessage(R.string.guest_revoke_assignment_confirm)
                    .setNegativeButton(android.R.string.cancel,null).setPositiveButton(R.string.guest_revoke_assignment,
                            (dialog,which) -> {
                                if (demo) model.revokeDemoAssignment(assignment);
                                else model.guestAccount().revokeAssignment(assignment.id());
                            }).show());
        }
    }

    private void chooseTeacherCollection(GuestApi.Link link) {
        var languages = app.lexiflow.data.StudyLanguages.SUPPORTED.stream()
                .filter(model.availableStatisticsLanguages()::contains).collect(java.util.stream.Collectors.toList());
        var labels = languages.stream().map(this::languageName).toArray(String[]::new);
        new MaterialAlertDialogBuilder(this).setTitle(link.name())
                .setItems(labels,(dialog,index) -> showTeacherCollectionOptions(link,languages.get(index)))
                .setNegativeButton(android.R.string.cancel,null).show();
    }

    private void showTeacherCollectionOptions(GuestApi.Link link,String language) {
        model.assignmentCollections(language,collections -> {
            if (isFinishing() || isDestroyed() || !model.canOpenTeacher()) return;
            var options = new java.util.ArrayList<String>();
            for (var deck : collections) options.add(deck.title()+" · "+wordCount(deck.wordCount()));
            options.add(getString(R.string.teacher_new_collection));
            options.add(getString(R.string.teacher_open_editorial));
            new MaterialAlertDialogBuilder(this).setTitle(getString(R.string.editorial_teacher_choose,languageName(language)))
                    .setItems(options.toArray(new String[0]),(dialog,which) -> {
                        if (which == collections.size()) {
                            collectionName(null,language,() -> showTeacherCollectionOptions(link,language));
                        } else if (which > collections.size()) chooseTeacherEditorial(link,language);
                        else if (collections.get(which).wordCount() == 0) {
                            addTeacherCollectionWords(link,language,collections.get(which).id());
                        } else new MaterialAlertDialogBuilder(this)
                                .setMessage(getString(R.string.guest_assign_confirm,options.get(which),link.name()))
                                .setNegativeButton(android.R.string.cancel,(alert,option) ->
                                        showTeacherCollectionOptions(link,language))
                                .setPositiveButton(R.string.guest_assign_collection,(alert,option) ->
                                        model.createAssignment(link,collections.get(which).id(),language)).show();
                    }).setNegativeButton(android.R.string.cancel,null).show();
        });
    }

    private void addTeacherCollectionWords(GuestApi.Link link,String language,long collectionId) {
        model.teacherCollectionWords(language,words -> {
            if (isFinishing() || isDestroyed() || !model.canOpenTeacher()) return;
            var picker = new MaterialAlertDialogBuilder(this).setTitle(R.string.collection_add_saved)
                    .setNegativeButton(android.R.string.cancel,(dialog,which) -> showTeacherCollectionOptions(link,language));
            if (words.isEmpty()) picker.setMessage(R.string.teacher_no_saved_words);
            else {
                var selected = new boolean[words.size()];
                picker.setMultiChoiceItems(words.stream().map(word -> word.spelling+" · "+savedTranslation(word))
                                .toArray(String[]::new),selected,(dialog,which,checked) -> selected[which] = checked)
                        .setPositiveButton(R.string.save,(dialog,which) -> {
                            var ids = new java.util.ArrayList<Long>();
                            for (int i=0;i<selected.length;i++) if (selected[i]) ids.add(words.get(i).id);
                            model.addTeacherCollectionWords(language,collectionId,ids,
                                    () -> showTeacherCollectionOptions(link,language));
                        });
            }
            picker.show();
        });
    }

    private void chooseTeacherEditorial(GuestApi.Link link,String language) {
        var catalog = model.curatedCollections.getValue();
        if (catalog == null) {
            Toast.makeText(this,R.string.curated_loading,Toast.LENGTH_SHORT).show();
            return;
        }
        var topics = catalog.stream().filter(topic -> language.equals(topic.language()))
                .collect(java.util.stream.Collectors.toList());
        var dialog = new MaterialAlertDialogBuilder(this).setTitle(R.string.curated_collections)
                .setNegativeButton(android.R.string.cancel,null);
        if (topics.isEmpty()) dialog.setMessage(R.string.teacher_no_editor_decks);
        else dialog.setItems(topics.stream().map(topic -> getString(topic.title())+" · "+wordCount(topic.words().size()))
                .toArray(String[]::new),(picker,index) -> {
                    var topic = topics.get(index);
                    new MaterialAlertDialogBuilder(this).setTitle(topic.title())
                            .setNegativeButton(android.R.string.cancel,null)
                            .setPositiveButton(R.string.curated_copy,(confirmation,which) ->
                                    model.copyTeacherCollection(topic,getString(topic.title()),() -> {
                                        if (!isFinishing() && !isDestroyed()) showTeacherCollectionOptions(link,language);
                                    })).show();
                });
        dialog.show();
    }

    private void renderProgress(LinearLayout rows,TextView heading,TextView body,FoundationViewModel.PersonalView state) {
        var stats = state.statistics();
        heading.setText(R.string.progress_library);
        body.setText(getString(R.string.progress_stage2_summary,stats.known(),stats.learning()));
        var languages = new java.util.ArrayList<>(model.availableStatisticsLanguages());
        if (!languages.isEmpty()) {
            var selected = model.statisticsLanguage();
            int position = languages.indexOf(selected) + 1;
            var labels = new String[languages.size()+1];
            labels[0] = getString(R.string.progress_all_languages);
            for (int i=0;i<languages.size();i++) {
                labels[i+1] = languageName(languages.get(i));
            }
            addOutlineAction(rows,labels[position],() -> new MaterialAlertDialogBuilder(this)
                    .setTitle(R.string.progress_language_filter).setSingleChoiceItems(labels,position,(dialog,which) -> {
                        dialog.dismiss();
                        model.filterStatistics(which == 0 ? null : languages.get(which-1));
                    }).setNegativeButton(android.R.string.cancel,null).show());
        }
        var ranks = model.homeRanks.getValue();
        if (ranks != null) {
            var art = editorialImage(EditorialArt.rank(false,ranks.general().index()),180,180);
            var position = (LinearLayout.LayoutParams)art.getLayoutParams();
            position.gravity = android.view.Gravity.CENTER_HORIZONTAL;
            var hero = editorialCard(rows,R.color.blue_pearl);
            var contents = new LinearLayout(this);
            contents.setOrientation(LinearLayout.VERTICAL);
            int inset = dp(20);
            contents.setPadding(inset,inset,inset,inset);
            hero.addView(contents);
            contents.addView(art,position);
            addRankProgress(contents,ranks.general(),false);
        }
        var first = metricRow(rows);
        addMetric(first,stats.known(),R.string.editorial_known_words);
        addMetric(first,stats.learning(),R.string.editorial_learning_words);
        addDetail(rows,getString(R.string.progress_tasks_value,stats.completed()));
        var streaks = editorialCard(rows,R.color.paper);
        var values = new LinearLayout(this);
        values.setBaselineAligned(false);
        values.setPadding(dp(6),0,dp(6),0);
        streaks.addView(values);
        addMetric(values,stats.currentStreak(),R.string.current_streak_caption);
        addMetric(values,stats.bestStreak(),R.string.best_streak_caption);
        findViewById(R.id.screen_panel).setVisibility(View.GONE);
        if (ranks != null) expandable(rows,R.string.rank_information,content -> {
            addSectionHeading(content,getString(R.string.editorial_general_ranks));
            addDetail(content,getString(R.string.rank_general_description));
            addRankGrid(content,ranks.general(),false);
            if (ranks.showMultilingual()) {
                addSectionHeading(content,getString(R.string.editorial_multilingual_ranks));
                addDetail(content,getString(R.string.rank_multilingual_description));
                addRankGrid(content,ranks.multilingual(),true);
            }
            addDetail(content,getString(R.string.progress_stage2_definition));
        });
        var activity = addBlock(rows,getString(R.string.progress_calendar));
        ((TextView)activity.getChildAt(0)).setGravity(android.view.Gravity.CENTER_HORIZONTAL);
        renderActivityCalendar(activity,stats,calendarMonth);
        addAction(rows,getString(R.string.study_home),() -> open(Screen.REVIEW));
    }

    private LinearLayout metricRow(LinearLayout rows) {
        var line = new LinearLayout(this);
        line.setBaselineAligned(false);
        rows.addView(line,new LinearLayout.LayoutParams(-1,-2));
        return line;
    }

    private void addMetric(LinearLayout row,int value,int label) {
        var column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setPadding(dp(8),dp(8),dp(8),dp(12));
        row.addView(column,new LinearLayout.LayoutParams(0,-2,1));
        var number = inflateArticleDetail(column);
        number.setTextAppearance(R.style.EditorialMetric);
        number.setText(String.valueOf(value));
        column.addView(number);
        addDetail(column,getString(label));
    }

    private void addRankGrid(LinearLayout rows,LearningRanks.Rank current,boolean multilingual) {
        var titles = getResources().getStringArray(multilingual ? R.array.multilingual_ranks : R.array.learning_ranks);
        for (int first=0;first<titles.length;first+=2) {
            var line = metricRow(rows);
            for (int index=first;index<first+2;index++) {
                var cell = new LinearLayout(this);
                cell.setOrientation(LinearLayout.VERTICAL);
                cell.setPadding(dp(6),dp(6),dp(6),dp(12));
                line.addView(cell,new LinearLayout.LayoutParams(0,-2,1));
                var art = editorialImage(EditorialArt.rank(multilingual,index),72,72);
                if (index > current.index()) art.setAlpha(.5f);
                cell.addView(art);
                addSectionHeading(cell,titles[index]);
                addDetail(cell,getString(R.string.editorial_rank_threshold,LearningRanks.threshold(multilingual,index)));
            }
        }
    }

    private void renderActivityCalendar(LinearLayout rows,LearningStatistics stats,java.time.YearMonth selected) {
        var calendar = new LinearLayout(this);
        calendar.setOrientation(LinearLayout.VERTICAL);
        rows.addView(calendar);
        var today = java.time.LocalDate.now();
        var current = java.time.YearMonth.from(today);
        var locale = interfaceLocale();
        var monthTitle = java.time.format.DateTimeFormatter.ofPattern("LLLL yyyy",locale);
        var dateFormat = java.time.format.DateTimeFormatter.ofPattern("d MMMM yyyy",locale);
        var controls = metricRow(calendar);
        var previous = calendarArrow(controls,"‹",R.string.editorial_calendar_previous,() -> {
            calendarMonth = selected.minusMonths(1);
            rows.removeView(calendar);
            renderActivityCalendar(rows,stats,calendarMonth);
        });
        previous.setEnabled(selected.isAfter(java.time.YearMonth.of(1970,1)));
        var title = inflateArticleDetail(controls);
        title.setText(monthTitle.format(selected));
        title.setGravity(android.view.Gravity.CENTER);
        controls.addView(title,new LinearLayout.LayoutParams(0,-2,1));
        calendarArrow(controls,"›",R.string.editorial_calendar_next,() -> {
            calendarMonth = selected.plusMonths(1);
            rows.removeView(calendar);
            renderActivityCalendar(rows,stats,calendarMonth);
        }).setEnabled(selected.isBefore(current));

        var days = stats.calendar(selected);
        int offset = selected.atDay(1).getDayOfWeek().getValue()-1;
        String[] weekdays = getResources().getStringArray(R.array.progress_weekdays);
        for (int start=-7;start<offset+days.size();start+=7) {
            var week = metricRow(calendar);
            for (int column=0;column<7;column++) {
                int index = start+column-offset;
                var cell = new TextView(this);
                cell.setGravity(android.view.Gravity.CENTER);
                cell.setMinHeight(dp(48));
                var params = new LinearLayout.LayoutParams(0,-2,1);
                params.setMargins(dp(1),dp(2),dp(1),dp(2));
                week.addView(cell,params);
                if (start < 0) {
                    cell.setText(weekdays[column]);
                } else if (index >= 0 && index < days.size()) {
                    var day = days.get(index);
                    int intensity = LearningStatistics.intensity(day.answers());
                    var shape = new android.graphics.drawable.GradientDrawable();
                    shape.setCornerRadius(dp(8));
                    shape.setColor(intensity == 0 ? getColor(R.color.paper) :
                            androidx.core.graphics.ColorUtils.blendARGB(getColor(R.color.paper),
                                    getColor(R.color.calendar_activity),.25f*intensity));
                    if (day.date().equals(today)) shape.setStroke(dp(1),getColor(R.color.editorial_accent));
                    cell.setBackground(shape);
                    cell.setText(String.valueOf(day.date().getDayOfMonth()));
                    cell.setTextColor(getColor(R.color.ink));
                    String detail = getString(R.string.progress_calendar_day,dateFormat.format(day.date()),day.answers());
                    cell.setContentDescription(detail);
                    cell.setEnabled(!day.date().isAfter(today));
                    if (cell.isEnabled()) {
                        cell.setFocusable(true);
                        cell.setOnClickListener(v -> new MaterialAlertDialogBuilder(this).setMessage(detail)
                                .setPositiveButton(android.R.string.ok,null).show());
                    }
                }
            }
        }
    }

    private MaterialButton calendarArrow(LinearLayout controls,String text,int label,Runnable action) {
        var button = new MaterialButton(this,null,androidx.appcompat.R.attr.borderlessButtonStyle);
        button.setText(text);
        button.setContentDescription(getString(label));
        button.setOnClickListener(v -> action.run());
        controls.addView(button,new LinearLayout.LayoutParams(dp(48),dp(48)));
        return button;
    }

    private String savedLabel(PersonalDatabase.Saved item) {
        boolean sourceAnswer = item.custom.isEmpty();
        String text = sourceAnswer ? item.answer : item.custom;
        String label = item.spelling + " · " + TranslationDisplay.answer(text,sourceAnswer,
                LocalDictionaryRepository.isResearchProfile(this));
        return item.note.isEmpty() ? label : label + "\n" + item.note;
    }

    private void savedMenu(PersonalDatabase.Saved item, FoundationViewModel.PersonalView state) {
        String[] options = getResources().getStringArray(R.array.saved_actions);
        String language = state.sourceLanguages().get(item.entryId);
        if ("ru".equals(language)) {
            String original = options[3];
            options[3] = options[4];
            options[4] = original;
        } else if (language == null) {
            options[3] = getString(R.string.card_word_to_translation);
            options[4] = getString(R.string.card_translation_to_word);
        }
        if (!item.answer.trim().isEmpty() || !item.custom.trim().isEmpty()) {
            options = java.util.Arrays.copyOf(options,options.length+1);
            options[options.length-1] = getString(R.string.study_saved_now);
        }
        new MaterialAlertDialogBuilder(this).setTitle(item.spelling).setItems(options,(dialog,choice) -> {
            switch (choice) {
                case 0 -> openSavedFromList(item);
                case 1 -> editSaved(item);
                case 2 -> chooseCollection(item,state);
                case 3 -> addCard(item,false);
                case 4 -> addCard(item,true);
                case 5 -> new MaterialAlertDialogBuilder(this).setTitle(R.string.remove_saved)
                        .setMessage(R.string.remove_saved_message).setNegativeButton(android.R.string.cancel,null)
                        .setPositiveButton(R.string.remove,(confirm,ignored) -> model.removeSaved(item.id)).show();
                case 6 -> model.learn(item);
                default -> { }
            }
        }).show();
    }

    private void editSaved(PersonalDatabase.Saved item) {
        View inputs = getLayoutInflater().inflate(R.layout.dialog_saved_edit,null);
        EditText translation = inputs.findViewById(R.id.edit_saved_translation);
        translation.setText(item.custom);
        EditText note = inputs.findViewById(R.id.edit_saved_note);
        note.setText(item.note);
        new MaterialAlertDialogBuilder(this).setTitle(item.spelling).setView(inputs)
                .setNegativeButton(android.R.string.cancel,null).setPositiveButton(R.string.save,(dialog,which) -> {
                    String customText = translation.getText().toString().trim();
                    String noteText = note.getText().toString().trim();
                    model.edit(item.id,customText,noteText);
                }).show();
    }

    private void chooseCollection(PersonalDatabase.Saved item, FoundationViewModel.PersonalView state) {
        if (state.collections().isEmpty()) {
            Toast.makeText(this,R.string.create_collection_first,Toast.LENGTH_SHORT).show();
            return;
        }
        CharSequence[] names = state.collections().stream().map(value -> value.name).toArray(CharSequence[]::new);
        new MaterialAlertDialogBuilder(this).setTitle(R.string.collections).setItems(names,(dialog,which) -> {
            var member = new PersonalDatabase.Member();
            member.collectionId = state.collections().get(which).id;
            member.savedId = item.id;
            model.changePersonal(library -> library.addMember(member));
        }).show();
    }

    private void collectionName(PersonalDatabase.Collection existing) {
        collectionName(existing,model.studyLanguage());
    }

    private void collectionName(PersonalDatabase.Collection existing,String language) {
        collectionName(existing,language,null);
    }

    private void collectionName(PersonalDatabase.Collection existing,String language,Runnable done) {
        EditText name = new EditText(this);
        name.setSingleLine(true);
        name.setHint(R.string.collection_name);
        if (existing != null) name.setText(existing.name);
        var dialog = new MaterialAlertDialogBuilder(this)
                .setTitle(existing == null ? R.string.create_collection : R.string.rename_collection).setView(name)
                .setNegativeButton(android.R.string.cancel,null).setPositiveButton(R.string.save,null).create();
        dialog.setOnShowListener(v -> dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener(button -> {
            String value = name.getText().toString().trim();
            if (value.isEmpty()) { name.setError(getString(R.string.collection_name)); return; }
            var state = model.personalView.getValue();
            if (state != null && state.collections().stream().anyMatch(row -> language.equals(row.targetLang) && row.name.equals(value)
                    && (existing == null || row.id != existing.id))) {
                name.setError(getString(R.string.collection_duplicate));
                return;
            }
            model.changePersonal(library -> {
                if (existing == null) {
                    if (library.collections(language).stream().anyMatch(row -> row.name.equals(value))) {
                        if (done != null) runOnUiThread(() -> {
                            Toast.makeText(this,R.string.collection_duplicate,Toast.LENGTH_SHORT).show();
                            done.run();
                        });
                        return;
                    }
                    var collection = new PersonalDatabase.Collection();
                    collection.name = value;
                    collection.targetLang = language;
                    if (library.create(collection) > 0 && done != null) runOnUiThread(done);
                } else {
                    library.rename(existing.id,value);
                }
            });
            dialog.dismiss();
        }));
        dialog.show();
    }

    private void renderCollection(LinearLayout rows,PersonalDatabase.Collection collection,
                                  FoundationViewModel.PersonalView state) {
        View management = getLayoutInflater().inflate(R.layout.content_block,rows,false);
        rows.addView(management);
        LinearLayout controls = management.findViewById(R.id.block_items);
        var header = new LinearLayout(this);
        header.setGravity(android.view.Gravity.CENTER_VERTICAL);
        var title = new TextView(this);
        applyHeading(title,R.style.PageHeading);
        title.setAccessibilityHeading(true);
        title.setText(collection.name);
        header.addView(title,new LinearLayout.LayoutParams(0,android.view.ViewGroup.LayoutParams.WRAP_CONTENT,1));
        menuIcon(header,getString(R.string.collection_actions),anchor -> collectionMenu(anchor,collection));
        rows.addView(header,rows.indexOfChild(management));
        addDetail(controls,getString(R.string.collection_words,state.rowCount()));
        Runnable addWords = () -> {
            if (state.collectionCandidates().isEmpty()) open(Screen.SEARCH);
            else addFromSaved(collection,state.collectionCandidates());
        };
        if (state.rowCount()==0) {
            addDetail(controls,getString(R.string.collection_empty));
            addAction(controls,getString(R.string.collection_add_saved),addWords).setGravity(android.view.Gravity.CENTER);
        } else {
            addAction(controls,getString(R.string.study_collection),() ->
                    model.startStudy(FoundationViewModel.STUDY_ALL,collection.id));
            addOutlineAction(controls,getString(R.string.collection_add_saved),addWords).setGravity(android.view.Gravity.CENTER);
        }
        addPageControls(rows,state);
        for (var item : state.saved()) {
            View card = wordRow(rows,item.spelling,savedTranslation(item),state.sourceLanguages().get(item.entryId),
                    () -> openSavedFromList(item));
            addMasteryRing(card.findViewById(R.id.result_line),state.mastery().get(item.id));
            card.setTag(item.id);
            menuIcon(card.findViewById(R.id.result_line),getString(R.string.collection_word_actions,item.spelling),anchor -> {
                var menu = new androidx.appcompat.widget.PopupMenu(this,anchor);
                menu.getMenu().add(R.string.collection_edit_word).setOnMenuItemClickListener(option -> {
                    editSaved(item);
                    return true;
                });
                menu.getMenu().add(R.string.remove_from_collection).setOnMenuItemClickListener(option -> {
                    model.changePersonal(library -> library.removeMember(collection.id,item.id));
                    return true;
                });
                menu.show();
            });
        }
    }

    private void menuIcon(LinearLayout row,String label,java.util.function.Consumer<View> openMenu) {
        var button = (android.widget.ImageButton)getLayoutInflater().inflate(R.layout.icon_action,row,false);
        button.setImageResource(R.drawable.ic_more);
        button.setContentDescription(label);
        button.setOnClickListener(openMenu::accept);
        row.addView(button);
    }

    private void collectionMenu(View anchor,PersonalDatabase.Collection collection) {
        var menu = new androidx.appcompat.widget.PopupMenu(this,anchor);
        menu.getMenu().add(R.string.rename_collection).setOnMenuItemClickListener(option -> {
            collectionName(collection);
            return true;
        });
        menu.getMenu().add(R.string.delete_collection).setOnMenuItemClickListener(option -> {
            new MaterialAlertDialogBuilder(this).setTitle(R.string.confirm_delete_collection)
                    .setMessage(R.string.delete_collection_message)
                    .setNegativeButton(android.R.string.cancel,null)
                    .setPositiveButton(R.string.remove,(dialog,which) -> model.deleteCollection(collection.id)).show();
            return true;
        });
        menu.show();
    }

    private void addFromSaved(PersonalDatabase.Collection collection,java.util.List<PersonalDatabase.Saved> candidates) {
        CharSequence[] labels = candidates.stream().map(this::savedLabel).toArray(CharSequence[]::new);
        new MaterialAlertDialogBuilder(this).setTitle(R.string.collection_add_recent).setItems(labels,(dialog,index) -> {
            var member = new PersonalDatabase.Member();
            member.collectionId = collection.id;
            member.savedId = candidates.get(index).id;
            model.changePersonal(library -> library.addMember(member));
        }).setNegativeButton(android.R.string.cancel,null).show();
    }

    private void addPageControls(LinearLayout rows,FoundationViewModel.PersonalView state) {
        int size = FoundationViewModel.PERSONAL_PAGE_SIZE;
        if (state.rowCount() <= size) return;
        TextView position = new TextView(this);
        position.setText(getString(R.string.personal_page_range,state.page()*size+1,
                Math.min((state.page()+1)*size,state.rowCount()),state.rowCount()));
        rows.addView(position);
        if (state.page() > 0) addAction(rows,getString(R.string.personal_previous_page),
                () -> openPersonalPage(state.page()-1));
        if ((state.page()+1)*size < state.rowCount()) addAction(rows,getString(R.string.personal_next_page),
                () -> openPersonalPage(state.page()+1));
    }

    private void openSavedFromList(PersonalDatabase.Saved item) {
        restoredPersonalScroll = findViewById(R.id.scroll).getScrollY();
        model.openSaved(item.entryId,item.senseId);
        render();
    }

    private void openPersonalPage(int page) {
        model.changePersonalPage(page);
        ((ScrollView) findViewById(R.id.scroll)).scrollTo(0,0);
    }

    private void addCard(PersonalDatabase.Saved item, boolean reverse) {
        var card = new PersonalDatabase.Card();
        card.savedId = item.id;
        card.reverse = reverse;
        card.due = System.currentTimeMillis();
        model.changePersonal(library -> library.addCard(card));
    }

    private void renderLearning(LinearLayout rows,FoundationViewModel.PersonalView state) {
        var learning = state.learning();
        boolean resume = model.canResumeStudy();
        if (resume) {
            addAction(rows,getString(R.string.study_resume),() -> open(Screen.STUDY));
            if (model.quiz().studyId() != null) addOutlineAction(rows,getString(R.string.study_interrupt),() ->
                    new MaterialAlertDialogBuilder(this).setMessage(R.string.study_finish_confirm)
                            .setNegativeButton(android.R.string.cancel,null)
                            .setPositiveButton(R.string.study_interrupt,(dialog,which) -> model.interruptStudy()).show())
                    .setGravity(android.view.Gravity.CENTER);
        }
        if (learning.ready == 0 && learning.unstudied > 0) {
            newWordsRow(rows,learning.unstudied);
            reviewWordsRow(rows,learning);
        } else {
            reviewWordsRow(rows,learning);
            newWordsRow(rows,learning.unstudied);
        }
        illustratedRow(rows,R.drawable.lf_art_gift_books,getString(R.string.study_by_collection),"",
                () -> open(Screen.COLLECTIONS));
        if (model.directStudy() && learning.cards > 0) {
            addOutlineAction(rows,getString(R.string.editorial_flashcards),model::startFlashcards);
        }
        var guest = model.guestAccount();
        if (guest != null && guest.student() && !guest.state.getValue().assignments().isEmpty()) {
            navigationRow(rows,R.drawable.ic_vocabulary,getString(R.string.editorial_assignments),"",false,
                    () -> open(Screen.ASSIGNMENTS));
        }
        if (learning.cards == 0) {
            var empty = addBlock(rows,getString(R.string.editorial_empty_learning));
            addDetail(empty,getString(R.string.editorial_empty_learning_body));
            addOutlineAction(empty,getString(state.savedCount()==0 ? R.string.study_find_word : R.string.study_open_saved),
                    () -> open(state.savedCount()==0 ? Screen.SEARCH : Screen.VOCABULARY));
        }
    }

    private void renderPreparation(LinearLayout rows) {
        var settings = model.studySettings();
        if (model.preparingStudy()) {
            addDetail(rows,getString(R.string.study_loading_body));
            return;
        }
        if (model.directStudy()) {
            if (model.preparationFailed()) {
                addDetail(rows,getString(R.string.editorial_prepare_error));
                addAction(rows,getString(R.string.editorial_retry),model::retryPreparation);
            } else {
                addDetail(rows,getString(R.string.quiz_none_available));
                addAction(rows,getString(R.string.study_find_word),() -> open(Screen.SEARCH));
                if (settings.premium()) addOutlineAction(rows,getString(R.string.settings),() -> open(Screen.SETTINGS));
            }
            addTextAction(rows,R.string.back,() -> getOnBackPressedDispatcher().onBackPressed());
            return;
        }
        if (model.studyDemo()) {
            addDetail(rows,getString(settings.premium() ? R.string.study_demo_premium : R.string.study_free_mode));
            addTextAction(rows,R.string.study_demo_settings,this::studyDemoSettings);
        } else if (settings.premium()) {
            addTextAction(rows,R.string.quiz_select_length,this::chooseStudyLength);
            addTextAction(rows,R.string.study_enabled_types,this::chooseStudyTypes);
        }
        var draft = model.preparedQuiz();
        if (draft == null || draft.finished()) {
            addDetail(rows,getString(R.string.quiz_none_available));
            if (settings.premium() && (settings.categories() & model.preparationTypes()) == 0) {
                addDetail(rows,getString(R.string.study_no_selected_types));
            }
            return;
        }
        addDetail(rows,getString(R.string.study_prepared,draft.total(),draft.newWords(),draft.wordsToReview()));
        addAction(rows,getString(R.string.study_begin),() -> {
            model.startPreparedStudy();
            renderPersonal();
        });
    }

    private void studyDemoSettings() {
        if (!model.studySettings().premium()) {
            new MaterialAlertDialogBuilder(this).setTitle(R.string.study_demo_settings)
                    .setItems(new String[]{getString(R.string.study_demo_premium)},(dialog,which) -> model.enableStudyPremium())
                    .setNegativeButton(android.R.string.cancel,null).show();
            return;
        }
        int[] labels = {R.string.quiz_select_length,R.string.study_enabled_types,R.string.study_use_free};
        String[] items = java.util.Arrays.stream(labels).mapToObj(this::getString).toArray(String[]::new);
        new MaterialAlertDialogBuilder(this).setTitle(R.string.study_demo_premium).setItems(items,(dialog,which) -> {
            switch (which) {
                case 0 -> chooseStudyLength();
                case 1 -> chooseStudyTypes();
                case 2 -> model.setStudySettings(StudySettings.FREE);
            }
        }).setNegativeButton(android.R.string.cancel,null).show();
    }

    private void newWordsRow(LinearLayout rows,int count) {
        illustratedRow(rows,R.drawable.lf_art_notebook,getString(R.string.study_new_mode),studyAvailability(count),
                count==0 ? null : () -> model.startStudy(FoundationViewModel.STUDY_NEW,0));
    }

    private void reviewWordsRow(LinearLayout rows,PersonalDatabase.LearningCounts learning) {
        String caption = getString(R.string.study_no_learned);
        if (learning.studied > 0) caption = learning.ready == 0
                ? getString(R.string.study_review_early) : getString(R.string.progress_ready,learning.ready);
        illustratedRow(rows,R.drawable.lf_art_calendar,getString(R.string.study_review_mode),caption,
                learning.studied==0 ? () -> new MaterialAlertDialogBuilder(this).setTitle(R.string.study_review_mode)
                        .setMessage(R.string.editorial_review_unavailable)
                        .setPositiveButton(learning.unstudied > 0 ? R.string.study_new_mode : R.string.study_find_word,
                                (dialog,which) -> {
                                    if (learning.unstudied > 0) model.startStudy(FoundationViewModel.STUDY_NEW,0);
                                    else open(Screen.SEARCH);
                                }).setNegativeButton(android.R.string.cancel,null).show()
                        : () -> model.startStudy(FoundationViewModel.STUDY_DUE,0));
    }

    private String studyAvailability(int count) {
        return count==0 ? getString(R.string.study_no_words) : getString(R.string.collection_words,count);
    }

    private void chooseStudyLength() {
        var settings = model.studySettings();
        int[] lengths = {10,20,30};
        String[] labels = java.util.Arrays.stream(lengths).mapToObj(value -> getString(R.string.quiz_length,value))
                .toArray(String[]::new);
        new MaterialAlertDialogBuilder(this).setTitle(R.string.quiz_select_length)
                .setSingleChoiceItems(labels,(settings.limit()-10)/10,(dialog,index) -> {
                    model.setStudySettings(new StudySettings(true,lengths[index],settings.categories()));
                    dialog.dismiss();
                }).setNegativeButton(android.R.string.cancel,null).show();
    }

    private void chooseStudyTypes() {
        var settings = model.studySettings();
        int[] names = {R.string.study_type_choice,R.string.study_type_written,R.string.study_type_letters,R.string.study_type_context};
        int available = model.screen() == Screen.SETTINGS ? StudySettings.BASE_TYPES : model.preparationTypes();
        int[] bits = java.util.stream.IntStream.range(0,names.length)
                .filter(index -> (available & (1<<index)) != 0).toArray();
        String[] labels = java.util.Arrays.stream(bits).mapToObj(index -> getString(names[index])).toArray(String[]::new);
        boolean[] checked = new boolean[bits.length];
        for (int i=0;i<checked.length;i++) checked[i] = (settings.categories() & (1<<bits[i])) != 0;
        var picker = new MaterialAlertDialogBuilder(this).setTitle(R.string.study_enabled_types);
        if (available != StudySettings.ALL) {
            picker.setTitle(R.string.study_available_types);
        }
        var dialog = picker
                .setMultiChoiceItems(labels,checked,(ignored,which,value) -> checked[which] = value)
                .setPositiveButton(R.string.save,null).setNegativeButton(android.R.string.cancel,null).create();
        dialog.setOnShowListener(ignored -> dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE).setOnClickListener(view -> {
            int mask = 0;
            for (int i=0;i<checked.length;i++) if (checked[i]) mask |= 1<<bits[i];
            if (mask == 0) {
                Toast.makeText(this,R.string.study_type_required,Toast.LENGTH_SHORT).show();
                return;
            }
            model.setStudySettings(new StudySettings(true,settings.limit(),mask));
            dialog.dismiss();
        }));
        dialog.show();
    }

    private void renderQuiz(LinearLayout rows) {
        var quiz = model.quiz();
        if (quiz == null) {
            addDetail(rows,getString(R.string.quiz_none_available));
            addAction(rows,getString(R.string.study_home),() -> open(Screen.REVIEW));
            return;
        }
        if (quiz.finished()) {
            View summary = getLayoutInflater().inflate(R.layout.quiz_summary,rows,false);
            var ranks = model.homeRanks.getValue();
            if (ranks != null) ((android.widget.ImageView)summary.findViewById(R.id.summary_picture))
                    .setImageResource(EditorialArt.rank(false,ranks.general().index()));
            ((TextView)summary.findViewById(R.id.summary_tasks)).setText(String.valueOf(quiz.answered()));
            ((TextView)summary.findViewById(R.id.summary_correct)).setText(String.valueOf(quiz.uniqueWords()));
            ((TextView)summary.findViewById(R.id.summary_words)).setText(String.valueOf(quiz.newlyKnown()));
            rows.addView(summary);
            if (quiz.saved()) {
                if (ranks != null) addRankProgress(rows,ranks.general(),false);
                addAction(rows,getString(R.string.study_done),() -> open(Screen.REVIEW));
                addOutlineAction(rows,getString(R.string.open_progress),() -> open(Screen.PROGRESS))
                        .setGravity(android.view.Gravity.CENTER);
            } else if (model.grading()) addDetail(rows,getString(R.string.quiz_saving));
            else addAction(rows,getString(R.string.quiz_retry_save),() -> { model.advanceQuiz(); renderPersonal(); });
            return;
        }
        var question = quiz.question();
        addSectionHeading(rows,getString(R.string.editorial_task_number,quiz.position()+1,quiz.total()));
        String instruction = switch (question.kind()) {
            case CHOICE -> !question.word().sourceAnswer() ? getString(R.string.quiz_personal_instruction)
                    : getString(R.string.quiz_instruction,searchDirection(
                    question.direction() == app.lexiflow.data.MasteryState.Direction.RU_TO_FOREIGN));
            case WRITTEN_TRANSLATION -> getString(R.string.quiz_written_instruction,languageName(model.studyLanguage()));
            case MISSING_LETTERS -> getString(R.string.quiz_letters_instruction);
            case CONTEXT_CHOICE -> getString(R.string.quiz_context_choice_instruction);
            case CONTEXT_INPUT -> getString(R.string.quiz_context_input_instruction);
        };
        addDetail(rows,instruction);
        var prompt = inflateArticleDetail(rows);
        prompt.setTextAppearance(R.style.PageHeading);
        prompt.setText(question.prompt());
        prompt.setAccessibilityHeading(true);
        boolean missing = model.directStudy() && question.kind() == app.lexiflow.data.MasteryState.Kind.MISSING_LETTERS;
        if (!missing || quiz.hasAnswer()) rows.addView(prompt);
        if (!question.cue().isEmpty()) {
            var cue = addDetail(rows,question.cue());
            if (missing) {
                cue.setTextAppearance(R.style.EditorialTranslation);
                cue.setAccessibilityHeading(true);
            }
        }
        if (!question.source().isEmpty()) addDetail(rows,question.source());

        boolean answered = quiz.hasAnswer();
        if (missing && !answered) renderMissingLetters(rows,question.prompt());
        else if (question.options().isEmpty() && !answered) renderTypedAnswer(rows);
        for (int i=0;i<question.options().size();i++) {
            int index = i;
            String option = question.options().get(i);
            boolean correct = question.correct().equals(option);
            var button = addAction(rows,R.layout.quiz_option,option,() -> {
                model.answerQuiz(index);
                renderPersonal();
            });
            if (model.recordingAnswer()) button.setEnabled(false);
            if (answered) {
                button.setOnClickListener(null);
                button.setClickable(false);
                if (correct || i==quiz.selected()) {
                    var color = android.content.res.ColorStateList.valueOf(
                            getColor(correct ? R.color.quiz_correct : R.color.quiz_wrong));
                    int accent = getColor(correct ? R.color.blue_pearl : R.color.rose_pearl);
                    button.setBackgroundTintList(android.content.res.ColorStateList.valueOf(
                            androidx.core.graphics.ColorUtils.blendARGB(getColor(R.color.paper),accent,0.3f)));
                    button.setIconResource(correct ? R.drawable.ic_check : R.drawable.ic_wrong);
                    button.setIconTint(color);
                    button.setStrokeColor(color);
                    button.setContentDescription(getString(correct ? R.string.quiz_correct_option
                            : R.string.quiz_wrong_option,option));
                }
            }
        }
        if (answered) {
            boolean correct = quiz.lastCorrect();
            addDetail(rows,getString(correct ? R.string.quiz_correct : R.string.quiz_incorrect));
            if (!correct && question.options().isEmpty()) addDetail(rows,getString(R.string.quiz_expected_answer,question.correct()));
            var article = model.answerArticle();
            if (article == null) addDetail(rows,getString(R.string.entry_unavailable));
            else renderEntry(rows,article,ArticleDisplay.selectedSense(article.entry(),question.word().senseId()),true);
            View next = findViewById(R.id.study_next);
            next.setVisibility(View.VISIBLE);
            next.setEnabled(!model.markingStudyKnown());
            next.setOnClickListener(view -> {
                model.advanceQuiz();
                renderPersonal();
                findViewById(R.id.scroll).scrollTo(0,0);
            });
        }
    }

    private void renderTypedAnswer(LinearLayout rows) {
        var input = new TextInputEditText(this);
        input.setHint(R.string.quiz_answer_hint);
        input.setSingleLine(true);
        input.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        input.setText(model.answerDraft());
        input.setEnabled(!model.recordingAnswer());
        rows.addView(input,new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,LinearLayout.LayoutParams.WRAP_CONTENT));
        var submit = addAction(rows,getString(R.string.quiz_submit),() -> {
            getSystemService(InputMethodManager.class).hideSoftInputFromWindow(input.getWindowToken(),0);
            model.submitTypedAnswer();
            renderPersonal();
        });
        submit.setEnabled(!model.recordingAnswer() && !model.answerDraft().trim().isEmpty());
        input.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence value,int start,int count,int after) {}
            @Override public void onTextChanged(CharSequence value,int start,int before,int count) {
                model.setAnswerDraft(value.toString());
                submit.setEnabled(!model.recordingAnswer() && !value.toString().trim().isEmpty());
            }
            @Override public void afterTextChanged(Editable value) {}
        });
    }

    private void renderMissingLetters(LinearLayout rows,String mask) {
        var scroll = new android.widget.HorizontalScrollView(this);
        var letters = new LinearLayout(this);
        letters.setGravity(android.view.Gravity.CENTER_VERTICAL);
        scroll.addView(letters);
        rows.addView(scroll);
        var slots = new java.util.ArrayList<EditText>();
        String[] drafts = model.answerDraft().split("\t",-1);
        for (int code : mask.codePoints().toArray()) {
            if (code != '_') {
                var fixed = new TextView(this);
                fixed.setTextAppearance(R.style.PanelHeading);
                fixed.setText(new String(Character.toChars(code)));
                fixed.setPadding(dp(3),0,dp(3),0);
                letters.addView(fixed);
                continue;
            }
            var slot = new TextInputEditText(this);
            slot.setId(View.generateViewId());
            slot.setSingleLine(true);
            slot.setGravity(android.view.Gravity.CENTER);
            slot.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
            slot.setContentDescription(getString(R.string.editorial_missing_letter,slots.size()+1));
            slot.setText(slots.size() < drafts.length ? drafts[slots.size()] : "");
            slot.setEnabled(!model.recordingAnswer());
            letters.addView(slot,new LinearLayout.LayoutParams(dp(48),dp(52)));
            slots.add(slot);
        }
        MaterialButton submit = addAction(rows,getString(R.string.quiz_submit),() -> {
            getSystemService(InputMethodManager.class).hideSoftInputFromWindow(letters.getWindowToken(),0);
            model.submitTypedAnswer();
            renderPersonal();
        });
        Runnable sync = () -> {
            var values = slots.stream().map(slot -> slot.getText().toString()).collect(java.util.stream.Collectors.toList());
            model.setAnswerDraft(String.join("\t",values));
            submit.setEnabled(!model.recordingAnswer() && !MissingLetters.answer(mask,values).isEmpty());
        };
        for (var slot : slots) slot.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence value,int start,int count,int after) {}
            @Override public void onTextChanged(CharSequence value,int start,int before,int count) { sync.run(); }
            @Override public void afterTextChanged(Editable value) {}
        });
        sync.run();
    }

    private void renderFlashcards(LinearLayout rows) {
        var deck = model.flashcards();
        if (deck == null) {
            addDetail(rows,getString(R.string.study_loading_body));
            return;
        }
        var card = deck.current();
        if (card == null) {
            addDetail(rows,getString(R.string.editorial_flashcards_done));
            addAction(rows,getString(R.string.study_home),() -> open(Screen.REVIEW));
            return;
        }
        addDetail(rows,getString(R.string.flashcards_remaining,deck.remaining()));
        var face = editorialCard(rows,deck.revealed() ? R.color.rose_pearl : R.color.blue_pearl);
        var contents = new LinearLayout(this);
        contents.setOrientation(LinearLayout.VERTICAL);
        contents.setGravity(android.view.Gravity.CENTER_HORIZONTAL);
        contents.setPadding(dp(20),dp(24),dp(20),dp(24));
        face.addView(contents);
        var text = new TextView(this);
        text.setTextAppearance(R.style.EditorialWord);
        text.setGravity(android.view.Gravity.CENTER);
        text.setText(deck.revealed() ? card.translation() : card.word());
        var wordLine = new LinearLayout(this);
        wordLine.setGravity(android.view.Gravity.CENTER);
        contents.addView(wordLine,new LinearLayout.LayoutParams(-2,-2));
        if (!deck.revealed()) addPronunciation(wordLine,card.word(),card.language());
        wordLine.addView(text,new LinearLayout.LayoutParams(-2,-2));
        var instruction = addDetail(contents,getString(deck.revealed() ? R.string.flashcards_show_word : R.string.editorial_flip));
        instruction.setGravity(android.view.Gravity.CENTER);
        instruction.setTextIsSelectable(false);
        instruction.setClickable(false);
        instruction.setFocusable(false);
        face.setFocusable(true);
        face.setOnClickListener(v -> { deck.flip(); renderPersonal(); });
        addOutlineAction(rows,getString(R.string.editorial_again),() -> { deck.advance(true); renderPersonal(); })
                .setGravity(android.view.Gravity.CENTER);
        addAction(rows,getString(R.string.editorial_next_card),() -> { deck.advance(false); renderPersonal(); });
    }

    private TextView addDetail(LinearLayout rows,CharSequence text) {
        TextView detail = inflateArticleDetail(rows);
        detail.setText(text);
        rows.addView(detail);
        return detail;
    }

    private void addSectionHeading(LinearLayout rows,CharSequence title) {
        TextView heading = (TextView)getLayoutInflater().inflate(R.layout.section_heading,rows,false);
        applyHeading(heading,R.style.PanelHeading);
        heading.setText(title);
        rows.addView(heading);
    }

    private LinearLayout addBlock(LinearLayout rows,CharSequence title) {
        View block = getLayoutInflater().inflate(R.layout.content_block,rows,false);
        rows.addView(block);
        LinearLayout content = block.findViewById(R.id.block_items);
        TextView heading = new TextView(this);
        applyHeading(heading,R.style.PanelHeading);
        heading.setAccessibilityHeading(true);
        heading.setText(title);
        content.addView(heading);
        return content;
    }

    private MaterialButton addAction(LinearLayout rows, CharSequence label, Runnable action) {
        return addAction(rows,R.layout.action_row,label,action);
    }

    private MaterialButton addOutlineAction(LinearLayout rows,CharSequence label,Runnable action) {
        return addAction(rows,R.layout.outline_action_row,label,action);
    }

    private MaterialButton addAction(LinearLayout rows,int layout,CharSequence label,Runnable action) {
        MaterialButton button = (MaterialButton) getLayoutInflater().inflate(layout,rows,false);
        button.setText(label);
        button.setOnClickListener(v -> action.run());
        rows.addView(button);
        return button;
    }

    private void rememberSearchPosition() {
        if (model.screen() == Screen.SEARCH
                && model.dictionaryView.getValue() != null
                && model.dictionaryView.getValue().status() == DictionaryRepository.Status.AVAILABLE) {
            model.setSearchScroll(findViewById(R.id.scroll).getScrollY());
        }
    }

    @Override protected void onSaveInstanceState(Bundle outState) {
        rememberSearchPosition();
        outState.putInt("guideCategory",guideCategory);
        outState.putString("guideLanguage",guideLanguage);
        outState.putString("calendarMonth",calendarMonth.toString());
        if (model.screen() == Screen.VOCABULARY || model.screen() == Screen.COLLECTIONS) {
            outState.putInt("personalScroll",findViewById(R.id.scroll).getScrollY());
        } else if (restoredPersonalScroll != null) {
            outState.putInt("personalScroll",restoredPersonalScroll);
        }
        super.onSaveInstanceState(outState);
    }

    @Override protected void onStop() {
        super.onStop();
        if (pronunciation != null) pronunciation.stop();
    }

    @Override protected void onResume() {
        super.onResume();
        updateTeacherNavigation();
        if (model.screen() == Screen.REVIEW || model.screen() == Screen.PROGRESS || model.screen() == Screen.PROFILE
                || model.screen() == Screen.STUDY) model.refreshPersonal();
    }

    @Override protected void onDestroy() {
        if (pronunciation != null) pronunciation.close();
        super.onDestroy();
    }
}
