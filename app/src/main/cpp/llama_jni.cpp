#include <jni.h>

#include "llama.h"

#include <algorithm>
#include <atomic>
#include <cstdint>
#include <memory>
#include <string>
#include <utility>
#include <vector>

namespace {

struct InferenceError {
    const char *message;
};

constexpr const char *overflow =
    "上下文不足，无法同时保留角色设定、最新消息和回复。请缩短设定或消息、减少回复长度，或选择上下文更长的模型。";

void fail(JNIEnv *env, const char *message) {
    if (env->ExceptionCheck()) return;
    jclass cls = env->FindClass("java/lang/IllegalStateException");
    if (cls) env->ThrowNew(cls, message);
}

// Keep exceptions and model-specific details (including private paths) out of the JVM.
template<class F>
auto invoke(JNIEnv *env, F fn) -> decltype(fn()) {
    try {
        return fn();
    } catch (const InferenceError &e) {
        fail(env, e.message);
    } catch (const std::bad_alloc &) {
        fail(env, "设备内存不足，请缩短上下文或使用更小的量化模型。");
    } catch (const std::exception &) {
        fail(env, "本地推理失败，请检查 GGUF 模型是否完整且兼容，或尝试更小的对话模型。");
    }
    return decltype(fn())();
}

std::string utf8(JNIEnv *env, jbyteArray bytes) {
    const jsize size = env->GetArrayLength(bytes);
    std::string text(size, '\0');
    env->GetByteArrayRegion(bytes, 0, size, reinterpret_cast<jbyte *>(text.data()));
    return text;
}

struct Chat {
    std::string system;
    std::vector<std::string> fields;
    std::vector<llama_chat_message> history;
    std::vector<size_t> starts{0};

    Chat(JNIEnv *env, jobjectArray chat) {
        const jsize count = env->GetArrayLength(chat);
        fields.reserve(count); // history stores pointers into these strings
        for (jsize i = 0; i < count; ++i) {
            auto bytes = static_cast<jbyteArray>(env->GetObjectArrayElement(chat, i));
            if (!bytes) throw std::bad_alloc();
            fields.emplace_back(utf8(env, bytes));
            env->DeleteLocalRef(bytes);
            if (i % 2 == 0) continue;
            const auto &role = fields[i - 1];
            const auto &content = fields[i];
            if (role == "system") {
                if (!system.empty()) system += "\n\n";
                system += content;
            } else {
                if (role == "user" && !history.empty()) starts.push_back(history.size());
                history.push_back({role.c_str(), content.c_str()});
            }
        }
    }

    // Only cut at user-turn boundaries. Measure the actual rendered prompt, including BOS,
    // role delimiters and the assistant prefix, rather than guessing from character counts.
    std::vector<llama_token> tokenize(const llama_model *model, int budget,
                                      const std::atomic<bool> &cancelled) const {
        const llama_vocab *vocab = llama_model_get_vocab(model);
        const char *tmpl = llama_model_chat_template(model, nullptr);
        std::vector<llama_chat_message> messages;
        std::string prompt;
        std::vector<llama_token> best, tokens;
        size_t low = 0, high = starts.size();
        for (size_t i = 0; low < high; i = low + (high - low) / 2) {
            if (cancelled) return {};
            messages.clear();
            if (!system.empty()) messages.push_back({"system", system.c_str()});
            messages.insert(messages.end(), history.begin() + starts[i], history.end());
            size_t estimate = system.size() + 64 * (messages.size() + 1);
            for (size_t j = starts[i]; j < history.size(); ++j) {
                estimate += std::char_traits<char>::length(history[j].content);
            }
            if (estimate > INT32_MAX) throw InferenceError{overflow};
            prompt.resize(estimate);
            auto render = [&] {
                return llama_chat_apply_template(tmpl, messages.data(), messages.size(), true,
                                                 prompt.data(), static_cast<int32_t>(prompt.size()));
            };
            int length = render();
            if (length < 0) {
                // llama.cpp supports common GGUF templates natively; default to ChatML for
                // unknown ones, just as llama_chat_apply_template does for a missing template.
                tmpl = "chatml";
                length = render();
            }
            if (length > static_cast<int>(prompt.size())) {
                prompt.resize(length);
                length = render();
            }
            if (length <= 0 || length > static_cast<int>(prompt.size())) {
                throw InferenceError{"无法应用模型的聊天模板，请使用支持对话的 GGUF 模型。"};
            }
            if (cancelled) return {};
            // A long-context model can advertise hundreds of thousands of tokens even for
            // a short chat. Size scratch space from the rendered bytes, not that maximum.
            tokens.resize(std::min(budget, std::max(256, length)));
            auto tokenize_prompt = [&] {
                return llama_tokenize(vocab, prompt.data(), length, tokens.data(),
                                      static_cast<int32_t>(tokens.size()), true, true);
            };
            int n = tokenize_prompt();
            if (n < 0 && n >= -budget && !cancelled) {
                tokens.resize(-n); // tokenizer expansion, including special tokens
                n = tokenize_prompt();
            }
            if (cancelled) return {};
            if (n > 0) {
                tokens.resize(n);
                best.swap(tokens);
                high = i;
            } else {
                low = i + 1;
            }
        }
        if (best.empty()) throw InferenceError{overflow};
        return best;
    }
};

struct Runtime {
    std::atomic<bool> cancelled{false};
    std::atomic<int> threads{1};
    std::string path;
    std::unique_ptr<llama_model, decltype(&llama_model_free)> model{nullptr, llama_model_free};
    std::unique_ptr<llama_context, decltype(&llama_free)> ctx{nullptr, llama_free};
    std::unique_ptr<llama_sampler, decltype(&llama_sampler_free)> sampler{nullptr, llama_sampler_free};
    llama_token previous = LLAMA_TOKEN_NULL;
    int remaining = 0;
    std::vector<llama_token> cached_prompt;
    int cached_limit = 0;
    jint prompt_tokens = 0, reused_tokens = 0, generated_tokens = 0;

    void discard_context() {
        ctx.reset();
        std::vector<llama_token>().swap(cached_prompt);
        cached_limit = 0;
    }

    void load(const std::string &file) {
        if (model && path == file) return;
        discard_context(); // a context borrows its model
        model.reset(); // never map two large models simultaneously
        path = file;
        auto params = llama_model_default_params();
        params.n_gpu_layers = 0;
        params.use_mmap = true;
        params.use_extra_bufts = false;
        params.progress_callback = [](float, void *data) {
            return !static_cast<Runtime *>(data)->cancelled.load();
        };
        params.progress_callback_user_data = this;
        model.reset(llama_model_load_from_file(file.c_str(), params));
        if (!model) {
            if (cancelled) return;
            throw InferenceError{"无法加载 GGUF 模型，请检查文件是否完整、格式是否兼容，或尝试更小的量化模型。"};
        }
        if (llama_model_has_encoder(model.get()) || !llama_model_has_decoder(model.get())) {
            model.reset();
            throw InferenceError{"此模型不支持文本续写，请选择用于对话的 GGUF 模型。"};
        }
    }

    // Only keep one small, fully rewindable causal KV cache. This is a retention
    // policy, not a limit on the contexts that can be used for a single request.
    bool cacheable() const {
        const auto *m = model.get();
        const uint32_t capacity = llama_n_ctx_seq(ctx.get());
        if (capacity > 4096 || !llama_get_memory(ctx.get()) || llama_model_n_swa(m) != 0 ||
            llama_model_is_recurrent(m) || llama_model_is_hybrid(m) || llama_model_is_diffusion(m)) {
            return false;
        }
        // Estimate the F16 K + V allocation, accounting for grouped-query attention.
        const int heads = llama_model_n_head(m), kv_heads = llama_model_n_head_kv(m);
        if (heads <= 0 || kv_heads <= 0) return false;
        const double bytes = 4.0 * capacity * llama_model_n_layer(m) * llama_model_n_embd(m) * kv_heads / heads;
        return bytes > 0 && bytes <= 128 * 1024 * 1024;
    }

    bool trim_to(llama_pos count) {
        auto memory = llama_get_memory(ctx.get());
        return llama_memory_seq_rm(memory, 0, count, -1) &&
               llama_memory_seq_pos_min(memory, 0) == 0 &&
               llama_memory_seq_pos_max(memory, 0) == count - 1;
    }

    int prepare_context(const std::vector<llama_token> &prompt, int limit, uint32_t required) {
        if (ctx && cached_limit == limit && required <= llama_n_ctx_seq(ctx.get())) {
            // Compare the actual templated, truncated token sequence. Never reuse logits:
            // even an identical prompt must decode its final token for the new sampler.
            const auto end = std::mismatch(prompt.begin(), prompt.end() - 1,
                                           cached_prompt.begin(), cached_prompt.end()).first;
            const int prefix = static_cast<int>(end - prompt.begin());
            if (prefix > 0 && trim_to(prefix)) return prefix;
        }
        discard_context();
        auto params = llama_context_default_params();
        // llama.cpp rounds capacity up internally. Use that slack for subsequent turns
        // rather than preallocating a full long-context cache on a phone.
        params.n_ctx = required;
        params.n_batch = params.n_ubatch = std::min(128u, required);
        params.n_threads = params.n_threads_batch = threads.load();
        params.abort_callback = [](void *data) { return static_cast<Runtime *>(data)->cancelled.load(); };
        params.abort_callback_data = this;
        ctx.reset(llama_init_from_model(model.get(), params));
        if (cancelled) return 0;
        if (!ctx) throw InferenceError{"无法创建推理上下文，请缩短对话、降低回复长度或换用更小的模型。"};
        if (llama_n_ctx_seq(ctx.get()) < required) throw InferenceError{overflow};
        return 0;
    }

    bool decode(llama_token *tokens, int count) {
        if (cancelled) return false;
        // Only the decode thread may mutate a live context, including a reused KV cache.
        const int target = threads.load();
        if (target != llama_n_threads(ctx.get())) llama_set_n_threads(ctx.get(), target, target);
        const int status = llama_decode(ctx.get(), llama_batch_get_one(tokens, count));
        if (cancelled) return false;
        if (status == 1) throw InferenceError{overflow};
        if (status != 0) throw InferenceError{"本地模型解码失败，请减小上下文或更换对话模型。"};
        return true;
    }

    void begin(JNIEnv *env, jbyteArray file, jobjectArray chat, int context_size, int max_tokens,
               float temperature, float top_p, float frequency_penalty, float presence_penalty, bool benchmark) {
        if (cancelled) return;
        if (benchmark) discard_context(); // Always measure a full prefill, never a cached test prompt.
        load(utf8(env, file));
        if (cancelled) return;
        const int limit = std::min(context_size, llama_model_n_ctx_train(model.get()));
        if (max_tokens >= limit) throw InferenceError{overflow};
        auto prompt = Chat(env, chat).tokenize(model.get(), limit - max_tokens, cancelled);
        if (cancelled) return;

        prompt_tokens = static_cast<int>(prompt.size());
        generated_tokens = 0;
        reused_tokens = prepare_context(prompt, limit, prompt_tokens + max_tokens);
        if (cancelled) return;
        const size_t batch = llama_n_batch(ctx.get());
        for (size_t i = reused_tokens; i < prompt.size(); i += batch) {
            if (!decode(prompt.data() + i, static_cast<int>(std::min(batch, prompt.size() - i)))) return;
        }
        // A truncated history can leave an oversized tokenizer scratch allocation.
        if (!benchmark && prompt.capacity() * sizeof(llama_token) <= 64 * 1024 && cacheable()) {
            cached_prompt = std::move(prompt);
            cached_limit = limit;
        } else {
            cached_prompt.clear();
        }

        sampler.reset(llama_sampler_chain_init(llama_sampler_chain_default_params()));
        if (frequency_penalty != 0 || presence_penalty != 0) {
            llama_sampler_chain_add(sampler.get(), llama_sampler_init_penalties(
                max_tokens, 1.0f, frequency_penalty, presence_penalty));
        }
        if (temperature == 0 || top_p == 0) {
            llama_sampler_chain_add(sampler.get(), llama_sampler_init_greedy());
        } else {
            llama_sampler_chain_add(sampler.get(), llama_sampler_init_temp(temperature));
            if (top_p < 1) llama_sampler_chain_add(sampler.get(), llama_sampler_init_top_p(top_p, 1));
            llama_sampler_chain_add(sampler.get(), llama_sampler_init_dist(LLAMA_DEFAULT_SEED));
        }
        remaining = max_tokens;
        previous = LLAMA_TOKEN_NULL;
    }

    jbyteArray next(JNIEnv *env) {
        const auto *vocab = llama_model_get_vocab(model.get());
        while (remaining > 0 && !cancelled) {
            if (previous != LLAMA_TOKEN_NULL && !decode(&previous, 1)) return nullptr;
            previous = llama_sampler_sample(sampler.get(), ctx.get(), -1);
            if (llama_vocab_is_eog(vocab, previous)) break;
            --remaining;
            ++generated_tokens;
            char small[128];
            char *piece = small;
            std::vector<char> large;
            int size = llama_token_to_piece(vocab, previous, small, sizeof(small), 0, false);
            if (size < 0) {
                large.resize(-size);
                piece = large.data();
                size = llama_token_to_piece(vocab, previous, piece, -size, 0, false);
                if (size < 0) throw InferenceError{"无法解码模型的输出词元，请更换模型。"};
            }
            if (size == 0) continue;
            jbyteArray bytes = env->NewByteArray(size);
            if (bytes) env->SetByteArrayRegion(bytes, 0, size, reinterpret_cast<const jbyte *>(piece));
            return bytes;
        }
        return nullptr;
    }
};

Runtime *runtime(jlong handle) {
    return reinterpret_cast<Runtime *>(handle);
}

} // namespace

#define JNI_METHOD(name) Java_com_companion_cc_data_local_inference_NativeLlama_##name

extern "C" JNIEXPORT jlong JNICALL JNI_METHOD(create)(JNIEnv *env, jobject) {
    return invoke(env, [] {
        // Do not log user prompts, model metadata or paths to logcat.
        llama_log_set([](ggml_log_level, const char *, void *) {}, nullptr);
        llama_backend_init();
        return reinterpret_cast<jlong>(new Runtime());
    });
}

extern "C" JNIEXPORT void JNICALL JNI_METHOD(setThreads)(JNIEnv *, jobject, jlong handle, jint threads) {
    runtime(handle)->threads = threads;
}

extern "C" JNIEXPORT void JNICALL JNI_METHOD(begin)(
        JNIEnv *env, jobject, jlong handle, jbyteArray path, jobjectArray chat, jint context_size,
        jint max_tokens, jfloat temperature, jfloat top_p, jfloat frequency_penalty, jfloat presence_penalty,
        jboolean benchmark) {
    invoke(env, [&] {
        runtime(handle)->begin(env, path, chat, context_size, max_tokens, temperature, top_p,
                               frequency_penalty, presence_penalty, benchmark);
    });
}

extern "C" JNIEXPORT jbyteArray JNICALL JNI_METHOD(next)(JNIEnv *env, jobject, jlong handle) {
    return invoke(env, [&] { return runtime(handle)->next(env); });
}

extern "C" JNIEXPORT void JNICALL JNI_METHOD(cancel)(JNIEnv *, jobject, jlong handle) {
    runtime(handle)->cancelled = true;
}

extern "C" JNIEXPORT void JNICALL JNI_METHOD(finish)(
        JNIEnv *env, jobject, jlong handle, jboolean completed, jintArray counts) {
    auto *rt = runtime(handle);
    rt->sampler.reset();
    rt->previous = LLAMA_TOKEN_NULL;
    rt->remaining = 0;
    rt->cancelled = false;
    // No generated suffix or partially decoded request can become the next prompt.
    if (!completed || rt->cached_prompt.empty() || !rt->trim_to(rt->prompt_tokens)) {
        rt->discard_context();
    }
    if (completed) {
        const jint values[] = {rt->prompt_tokens, rt->reused_tokens, rt->generated_tokens};
        env->SetIntArrayRegion(counts, 0, 3, values);
    }
}

extern "C" JNIEXPORT void JNICALL JNI_METHOD(destroy)(JNIEnv *, jobject, jlong handle) {
    delete runtime(handle);
    llama_backend_free();
}
