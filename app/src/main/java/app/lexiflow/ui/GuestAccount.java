package app.lexiflow.ui;

import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Handler;
import androidx.lifecycle.MutableLiveData;
import app.lexiflow.R;
import java.io.IOException;
import java.security.GeneralSecurityException;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.function.Predicate;
import org.json.JSONException;

/** Guest-only account state. The API never receives the user's personal vocabulary or history. */
final class GuestAccount implements AutoCloseable {
    private final GuestApi api;
    private final GuestSessionStore store;
    private final Handler main;
    private final Predicate<GuestApi.Assignment> validatesAssignment;
    private final java.util.concurrent.ExecutorService network = Executors.newSingleThreadExecutor();
    private final String bot;
    private final android.content.SharedPreferences sharing;
    private static final String SHARED_PROFILE = "shared-profile";
    private static final String SWITCHED = "multiple-accounts";
    private String token;
    private GuestApi.AssignmentDraft pendingDraft;
    private String pendingRequestId;
    private boolean closed;

    record State(boolean busy,boolean savedSession,GuestApi.Account account,
                 List<GuestApi.Link> links,List<GuestApi.Assignment> assignments,int unavailable,int message) {
        static State empty(int message) { return new State(false,false,null,List.of(),List.of(),0,message); }
    }
    final MutableLiveData<State> state = new MutableLiveData<>(State.empty(0));
    final MutableLiveData<String> invitation = new MutableLiveData<>();
    private final Runnable entitlementExpired = () -> state.setValue(state.getValue());

    GuestAccount(Context context,Handler main,Predicate<GuestApi.Assignment> validatesAssignment) {
        this.main = main;
        this.validatesAssignment = validatesAssignment;
        sharing = context.getSharedPreferences("guest-device-progress",Context.MODE_PRIVATE);
        android.os.Bundle config = null;
        try {
            config = context.getPackageManager().getApplicationInfo(context.getPackageName(),
                    PackageManager.GET_META_DATA).metaData;
        } catch (PackageManager.NameNotFoundException ignored) {
            // A configuration is optional for the standalone offline APK.
        }
        var origin = GuestApi.validOrigin(config == null ? null : config.getString("app.lexiflow.guest.API_ORIGIN"));
        String botName = config == null ? "" : config.getString("app.lexiflow.guest.BOT_USERNAME","");
        bot = botName.matches("[A-Za-z][A-Za-z0-9_]{4,31}") && !botName.equals("unconfigured")
                ? "https://t.me/" + botName : null;
        api = origin == null ? null : new GuestApi(origin);
        store = origin == null ? null : new GuestSessionStore(context,origin.toString());
    }

    boolean configured() { return api != null; }
    String bot() { return bot; }

    boolean premium() {
        var account = state.getValue().account();
        return account != null && account.premiumNow();
    }

    boolean teacher() {
        var account = state.getValue().account();
        return account != null && "teacher".equals(account.role()) && account.premiumNow();
    }

    boolean student() {
        var account = state.getValue().account();
        return account != null && "student".equals(account.role());
    }

    void refresh() {
        run(() -> {
            if (token == null) {
                try {
                    token = store.read();
                } catch (IOException | GeneralSecurityException invalid) {
                    store.delete();
                    return State.empty(R.string.guest_session_expired);
                }
            }
            return token == null ? State.empty(0) : snapshot(api.me(token));
        });
    }

    void exchange(String code) {
        run(() -> {
            try {
                var session = api.exchange(code);
                store.write(session.token());
                token = session.token();
                return snapshot(session.account());
            } catch (GuestApi.Rejected rejected) {
                if (rejected.status == 401 || rejected.status == 422) return State.empty(R.string.guest_code_rejected);
                if (rejected.status == 429) return State.empty(R.string.guest_code_rate_limited);
                throw rejected;
            }
        });
    }

    void logout() {
        run(() -> {
            int message = 0;
            try {
                if (token != null) api.logout(token);
            } catch (GuestApi.Rejected rejected) {
                if (rejected.status != 401) message = R.string.guest_local_logout;
            } catch (IOException offline) {
                message = R.string.guest_local_logout;
            } finally {
                token = null;
                pendingDraft = null;
                pendingRequestId = null;
                store.delete();
            }
            return State.empty(message);
        });
    }

    void invite() {
        run(() -> {
            var link = api.invite(token);
            main.post(() -> { if (!closed) invitation.setValue(link); });
            return snapshot(api.me(token));
        });
    }

    void revoke(String id) {
        run(() -> {
            api.revokeLink(token,id);
            return snapshot(api.me(token));
        });
    }

    void assign(GuestApi.AssignmentDraft draft) {
        run(() -> {
            if (!draft.equals(pendingDraft)) {
                pendingDraft = draft;
                pendingRequestId = java.util.UUID.randomUUID().toString();
            }
            api.createAssignment(token,draft,pendingRequestId);
            pendingDraft = null;
            pendingRequestId = null;
            return snapshot(api.me(token));
        });
    }

    String accountId() {
        var account = state.getValue().account();
        return account == null ? null : account.id();
    }

    boolean canShareProgress(String accountId) {
        return accountId != null && accountId.equals(accountId())
                && accountId.equals(sharing.getString(SHARED_PROFILE,null));
    }

    static String observeSharingAccount(String previous,String accountId) {
        return previous == null ? accountId : previous.equals(accountId) ? previous : SWITCHED;
    }

    void sync(GuestApi.Assignment assignment,int count,String accountId) {
        if (!canShareProgress(accountId)) return;
        run(() -> {
            api.syncProgress(token,assignment,count);
            return snapshot(api.me(token));
        });
    }

    void revokeAssignment(String id) {
        run(() -> {
            api.revokeAssignment(token,id);
            return snapshot(api.me(token));
        });
    }

    private State snapshot(GuestApi.Account account) throws IOException, JSONException {
        if ("teacher".equals(account.role()) && !account.premiumNow()) {
            return new State(false,true,account,List.of(),List.of(),0,0);
        }
        try {
            var dashboard = api.dashboard(token);
            var available = dashboard.assignments().stream().filter(validatesAssignment)
                    .collect(java.util.stream.Collectors.toList());
            return new State(false,true,account,dashboard.links(),available,
                    dashboard.assignments().size() - available.size(),0);
        } catch (GuestApi.Rejected rejected) {
            if (rejected.status == 401) throw rejected;
            return new State(false,true,account,List.of(),List.of(),0,R.string.guest_dashboard_error);
        } catch (IOException | JSONException invalidDashboard) {
            return new State(false,true,account,List.of(),List.of(),0,R.string.guest_dashboard_error);
        }
    }

    private interface Operation {
        State perform() throws IOException, JSONException, GeneralSecurityException;
    }

    private void run(Operation operation) {
        State previous = state.getValue();
        if (api == null || closed || previous.busy()) return;
        state.setValue(new State(true,previous.savedSession(),previous.account(),previous.links(),previous.assignments(),
                previous.unavailable(),0));
        network.execute(() -> {
            State next;
            try {
                next = operation.perform();
            } catch (GuestApi.Rejected rejected) {
                if (rejected.status == 401) {
                    token = null;
                    pendingDraft = null;
                    pendingRequestId = null;
                    store.delete();
                    next = State.empty(R.string.guest_session_expired);
                } else {
                    next = new State(false,token != null,null,List.of(),List.of(),0,R.string.guest_request_error);
                }
            } catch (IOException | JSONException | GeneralSecurityException | RuntimeException failure) {
                next = new State(false,token != null,null,List.of(),List.of(),0,R.string.guest_request_error);
            }
            State completed = next;
            main.post(() -> {
                if (closed) return;
                if (completed.account() != null) {
                    String previousOwner = sharing.getString(SHARED_PROFILE,null);
                    String owner = observeSharingAccount(previousOwner,completed.account().id());
                    if (!owner.equals(previousOwner)) sharing.edit().putString(SHARED_PROFILE,owner).apply();
                }
                state.setValue(completed);
                main.removeCallbacks(entitlementExpired);
                var account = completed.account();
                if (account != null && account.premiumNow()) {
                    long delay = Math.max(1, account.validUntil().toEpochMilli() - System.currentTimeMillis() + 1);
                    main.postDelayed(entitlementExpired,delay);
                }
            });
        });
    }

    @Override public void close() {
        closed = true;
        main.removeCallbacks(entitlementExpired);
        network.shutdown();
    }
}
