// Schmale Brücke zwischen Kotlin (app.pixie.local.LlamaNative) und llama.cpp.
// Texte gehen als UTF-8-Bytes hin und her, damit Umlaute und Emojis auch an Token-Grenzen heil bleiben.
#include <jni.h>
#include <algorithm>
#include <atomic>
#include <string>
#include <vector>
#include <cmath>
#include "llama.h"

namespace {
struct Session {
    llama_model * model = nullptr;
    llama_context * ctx = nullptr;
    std::vector<llama_token> cached;      // Tokens, die schon im Kontext liegen (spart erneutes Lesen des Systemtexts)
    std::atomic<bool> stop{false};
};

void fail(JNIEnv * env, const std::string & msg) {
    if (env->ExceptionCheck()) return;
    env->ThrowNew(env->FindClass("java/lang/IllegalStateException"), msg.c_str());
}
std::string bytes(JNIEnv * env, jbyteArray a) {
    if (!a) return "";
    std::string s((size_t) env->GetArrayLength(a), '\0');
    env->GetByteArrayRegion(a, 0, (jsize) s.size(), reinterpret_cast<jbyte *>(&s[0]));
    return s;
}
jbyteArray toArray(JNIEnv * env, const std::string & s) {
    jbyteArray a = env->NewByteArray((jsize) s.size());
    if (a) env->SetByteArrayRegion(a, 0, (jsize) s.size(), reinterpret_cast<const jbyte *>(s.data()));
    return a;
}
std::vector<llama_token> tokenize(const llama_vocab * v, const std::string & s, bool special) {
    int n = -llama_tokenize(v, s.data(), (int) s.size(), nullptr, 0, special, special);
    std::vector<llama_token> t((size_t) std::max(0, n));
    if (n > 0) llama_tokenize(v, s.data(), (int) s.size(), t.data(), n, special, special);
    return t;
}
// Rechnet Tokens in Stücken. Nur das letzte braucht eine Vorhersage. 0 = gut, 1 = kein Platz, 2 = abgebrochen, <0 = Fehler
int feed(Session * s, const std::vector<llama_token> & t, size_t from, bool embed) {
    const size_t step = llama_n_batch(s->ctx);
    llama_batch b = llama_batch_init((int) step, 0, 1);
    int rc = 0;
    for (size_t i = from; i < t.size() && rc == 0; i += step) {
        const size_t n = std::min(step, t.size() - i);
        b.n_tokens = (int) n;
        for (size_t k = 0; k < n; k++) {
            b.token[k] = t[i + k]; b.pos[k] = (llama_pos) (i + k); b.n_seq_id[k] = 1; b.seq_id[k][0] = 0;
            b.logits[k] = embed || i + k + 1 == t.size();
        }
        rc = llama_decode(s->ctx, b);
    }
    llama_batch_free(b);
    return rc;
}
}

#define FN(name) JNIEXPORT JNICALL Java_app_pixie_local_LlamaNative_##name

extern "C" {

jlong FN(load)(JNIEnv * env, jobject, jbyteArray path, jint nCtx, jint threads, jboolean embed) {
    static const bool init = [] { llama_log_set([](ggml_log_level, const char *, void *) {}, nullptr); llama_backend_init(); return true; }();
    (void) init;
    auto mp = llama_model_default_params();
    mp.n_gpu_layers = 0;
    llama_model * m = llama_model_load_from_file(bytes(env, path).c_str(), mp);
    if (!m) { fail(env, "MODEL"); return 0; }
    auto * s = new Session();
    auto cp = llama_context_default_params();
    const int train = llama_model_n_ctx_train(m);
    cp.n_ctx = (uint32_t) (train > 0 ? std::min((int) nCtx, train) : nCtx);
    cp.n_batch = 512; cp.n_ubatch = 512;
    cp.n_threads = threads; cp.n_threads_batch = threads;
    cp.embeddings = embed;
    if (embed) { cp.pooling_type = LLAMA_POOLING_TYPE_MEAN; }
    cp.abort_callback = [](void * p) { return static_cast<Session *>(p)->stop.load(); };
    cp.abort_callback_data = s;
    s->model = m;
    s->ctx = llama_init_from_model(m, cp);
    if (!s->ctx) { llama_model_free(m); delete s; fail(env, "MEMORY"); return 0; }
    return reinterpret_cast<jlong>(s);
}

void FN(free)(JNIEnv *, jobject, jlong h) {
    auto * s = reinterpret_cast<Session *>(h);
    if (!s) return;
    llama_free(s->ctx); llama_model_free(s->model); delete s;
}

void FN(cancel)(JNIEnv *, jobject, jlong h) { if (h) reinterpret_cast<Session *>(h)->stop = true; }

jint FN(contextSize)(JNIEnv *, jobject, jlong h) { return (jint) llama_n_ctx(reinterpret_cast<Session *>(h)->ctx); }

jint FN(countTokens)(JNIEnv * env, jobject, jlong h, jbyteArray text) {
    auto * s = reinterpret_cast<Session *>(h);
    return (jint) tokenize(llama_model_get_vocab(s->model), bytes(env, text), true).size();
}

jbyteArray FN(chatTemplate)(JNIEnv * env, jobject, jlong h) {
    const char * t = llama_model_chat_template(reinterpret_cast<Session *>(h)->model, nullptr);
    return toArray(env, t ? t : "");
}

// Setzt die Unterhaltung in das Format, das dieses Modell gelernt hat. Unbekannte Vorlagen bekommen das verbreitete ChatML.
jbyteArray FN(format)(JNIEnv * env, jobject, jlong h, jobjectArray roles, jobjectArray texts) {
    auto * s = reinterpret_cast<Session *>(h);
    const jsize n = env->GetArrayLength(roles);
    std::vector<std::string> r, t; size_t len = 256;
    for (jsize i = 0; i < n; i++) {
        auto a = (jbyteArray) env->GetObjectArrayElement(roles, i); auto b = (jbyteArray) env->GetObjectArrayElement(texts, i);
        r.push_back(bytes(env, a)); t.push_back(bytes(env, b)); len += 2 * t.back().size() + 128;
        env->DeleteLocalRef(a); env->DeleteLocalRef(b);
    }
    std::vector<llama_chat_message> msgs;
    for (size_t i = 0; i < r.size(); i++) msgs.push_back({ r[i].c_str(), t[i].c_str() });
    std::vector<char> buf(len);
    const char * tmpl = llama_model_chat_template(s->model, nullptr);
    int got = tmpl ? llama_chat_apply_template(tmpl, msgs.data(), msgs.size(), true, buf.data(), (int) buf.size()) : -1;
    if (got < 0) got = llama_chat_apply_template("chatml", msgs.data(), msgs.size(), true, buf.data(), (int) buf.size());
    if (got > (int) buf.size()) { buf.resize((size_t) got); got = llama_chat_apply_template(tmpl ? tmpl : "chatml", msgs.data(), msgs.size(), true, buf.data(), got); }
    if (got < 0) { fail(env, "TEMPLATE"); return nullptr; }
    return toArray(env, std::string(buf.data(), (size_t) got));
}

// Schreibt die Antwort Stück für Stück an sink.onBytes(byte[]). Rückgabe: Zahl der geschriebenen Tokens.
jint FN(generate)(JNIEnv * env, jobject, jlong h, jbyteArray prompt, jint maxTokens, jfloat temp, jint seed, jbyteArray grammar, jbyteArray trigger, jobject sink) {
    auto * s = reinterpret_cast<Session *>(h);
    const llama_vocab * v = llama_model_get_vocab(s->model);
    s->stop = false;
    auto t = tokenize(v, bytes(env, prompt), true);
    const size_t room = llama_n_ctx(s->ctx);
    if (t.empty() || t.size() + 16 > room) { fail(env, "TOO_LONG"); return 0; }

    // Gleichen Anfang wiederverwenden. Mindestens ein Token muss neu gerechnet werden, sonst fehlt die Vorhersage.
    size_t same = 0;
    while (same < s->cached.size() && same + 1 < t.size() && s->cached[same] == t[same]) same++;
    auto mem = llama_get_memory(s->ctx);
    if (!llama_memory_seq_rm(mem, 0, (llama_pos) same, -1)) { llama_memory_clear(mem, true); same = 0; }
    s->cached.clear();
    int rc = feed(s, t, same, false);
    if (rc != 0) {
        llama_memory_clear(mem, true);
        if (rc == 2 || s->stop) return 0;
        fail(env, rc == 1 ? "TOO_LONG" : "DECODE"); return 0;
    }

    llama_sampler * chain = llama_sampler_chain_init(llama_sampler_chain_default_params());
    const std::string g = bytes(env, grammar), tr = bytes(env, trigger);
    if (!g.empty()) {
        const char * pats[] = { tr.c_str() };
        llama_sampler * gs = tr.empty() ? llama_sampler_init_grammar(v, g.c_str(), "root")
                                        : llama_sampler_init_grammar_lazy_patterns(v, g.c_str(), "root", pats, 1, nullptr, 0);
        if (!gs) { llama_sampler_free(chain); s->cached = t; fail(env, "GRAMMAR"); return 0; }
        llama_sampler_chain_add(chain, gs);
    }
    if (temp <= 0) llama_sampler_chain_add(chain, llama_sampler_init_greedy());
    else {
        llama_sampler_chain_add(chain, llama_sampler_init_top_k(40));
        llama_sampler_chain_add(chain, llama_sampler_init_top_p(0.95f, 1));
        llama_sampler_chain_add(chain, llama_sampler_init_min_p(0.05f, 1));
        llama_sampler_chain_add(chain, llama_sampler_init_temp(temp));
        llama_sampler_chain_add(chain, llama_sampler_init_dist((uint32_t) seed));
    }

    jmethodID on = env->GetMethodID(env->GetObjectClass(sink), "onBytes", "([B)V");
    int made = 0; char piece[256]; std::string error;
    try {
        while (made < maxTokens && t.size() < room && !s->stop) {
            const llama_token id = llama_sampler_sample(chain, s->ctx, -1);
            if (llama_vocab_is_eog(v, id)) break;
            const int n = llama_token_to_piece(v, id, piece, sizeof(piece), 0, false);
            if (n > 0) {
                jbyteArray a = toArray(env, std::string(piece, (size_t) n));
                env->CallVoidMethod(sink, on, a);
                env->DeleteLocalRef(a);
                if (env->ExceptionCheck()) break;
            }
            made++;
            t.push_back(id);
            rc = feed(s, t, t.size() - 1, false);
            if (rc != 0) { t.pop_back(); if (rc != 2 && !s->stop) error = "DECODE"; break; }
        }
    } catch (const std::exception & e) { error = "GRAMMAR"; }
    llama_sampler_free(chain);
    // Nach einem Abbruch ist der Zustand im Kontext ungewiss, dann lieber neu lesen.
    if (s->stop || !error.empty()) llama_memory_clear(mem, true); else s->cached = t;
    if (!error.empty()) fail(env, error);
    return made;
}

// Bedeutung eines kurzen Textes als Zahlenreihe der Länge 1, für die Suche nach Ähnlichem.
jfloatArray FN(embed)(JNIEnv * env, jobject, jlong h, jbyteArray text) {
    auto * s = reinterpret_cast<Session *>(h);
    s->stop = false;
    auto t = tokenize(llama_model_get_vocab(s->model), bytes(env, text), true);
    if (t.size() > 512) t.resize(512);
    if (t.empty()) return env->NewFloatArray(0);
    if (auto mem = llama_get_memory(s->ctx)) llama_memory_clear(mem, true);
    if (feed(s, t, 0, true) != 0) { fail(env, "DECODE"); return nullptr; }
    const float * e = llama_get_embeddings_seq(s->ctx, 0);
    if (!e) { fail(env, "NO_EMBEDDING"); return nullptr; }
    const int n = llama_model_n_embd(s->model);
    std::vector<float> out(e, e + n); double sum = 0;
    for (float x : out) sum += x * x;
    const float k = sum > 0 ? (float) (1.0 / std::sqrt(sum)) : 0.f;
    for (float & x : out) x *= k;
    jfloatArray a = env->NewFloatArray(n);
    if (a) env->SetFloatArrayRegion(a, 0, n, out.data());
    return a;
}
}
