/**
 * WebCar AI plugins shim — GitHub Pages edition.
 *
 * Replaces the old PHP + ai_engine.php backends of the AI-powered WebCar
 * plugins (ask, tasks, quiz, news, paint) with pure client-side code:
 *
 *   - AI engine: configured by the user in an in-app dialog (🤖 button).
 *       · "openai"  : any OpenAI-compatible /chat/completions endpoint
 *       · "gemini"  : Google Gemini generateContent API
 *     Settings live in localStorage (webcar_ai_config). Nothing is bundled.
 *   - Task/quiz/stats storage → localStorage
 *   - RSS feeds → fetched through a public CORS proxy (api.allorigins.win),
 *     parsed with DOMParser, cached 10 min in the Cache API
 *   - Image generation (paint) → OpenAI-compatible endpoint (data URL in
 *     text) or Gemini image model, per user config
 *
 * It patches window.fetch so "?api=" requests are served locally with the
 * exact JSON shapes the PHP endpoints returned.
 */
(function () {
    'use strict';

    // ── config ───────────────────────────────────────────────────────────────

    var CONFIG_KEY = 'webcar_ai_config';

    function getConfig() {
        try {
            var raw = localStorage.getItem(CONFIG_KEY);
            if (raw) return JSON.parse(raw) || {};
        } catch (e) {}
        return {};
    }

    function setConfig(cfg) {
        localStorage.setItem(CONFIG_KEY, JSON.stringify(cfg || {}));
    }

    function hasConfig() {
        var c = getConfig();
        if (c.engine === 'gemini') return !!c.geminiKey;
        return !!c.openaiUrl;
    }

    function noConfigError() {
        return "Motor d'IA no configurat. Toca el botó 🤖 per configurar un endpoint OpenAI-compatible o una clau de Gemini.";
    }

    // ── AI engine (client-side port of ai_engine.php) ────────────────────────

    /**
     * aiComplete(opts) → Promise<{ok, text, usage:{input,output}, images?}>
     * opts: engine ('openai'|'gemini'), system, history [{role,text}],
     *       prompt, userParts [{text}|{image(mime+data)}], temperature,
     *       maxTokens, jsonMode, jsonSchema {name,schema}, imageOutput,
     *       geminiModel, reasoning ('none' default)
     */
    function aiComplete(opts) {
        var cfg = getConfig();
        var engine = opts.engine || cfg.engine || 'openai';

        if (engine === 'gemini') {
            if (!cfg.geminiKey) return Promise.resolve({ ok: false, error: noConfigError() });
            return geminiComplete(cfg, opts);
        }
        // openai (default)
        if (!cfg.openaiUrl) return Promise.resolve({ ok: false, error: noConfigError() });
        return openaiComplete(cfg, opts);
    }

    function stripThink(text) {
        text = String(text || '').replace(/<think>[\s\S]*?<\/think>/g, '');
        text = text.replace(/<\|(?:im_end|endoftext|eot_id)\|>/g, '');
        return text.trim();
    }

    function openaiComplete(cfg, opts) {
        var messages = [];
        if (opts.system) messages.push({ role: 'system', content: opts.system });
        (opts.history || []).forEach(function (t) {
            if (!t || !t.text) return;
            messages.push({ role: t.role === 'user' ? 'user' : 'assistant', content: t.text });
        });

        if (opts.userParts && opts.userParts.length) {
            var content = [];
            opts.userParts.forEach(function (p) {
                if (p.text) content.push({ type: 'text', text: p.text });
                else if (p.image) content.push({ type: 'image_url', image_url: { url: 'data:' + p.mime + ';base64,' + p.image } });
            });
            messages.push({ role: 'user', content: content });
        } else {
            messages.push({ role: 'user', content: opts.prompt || '' });
        }

        var body = {
            model: opts.model || cfg.openaiModel || 'gpt-4o-mini',
            messages: messages,
            temperature: opts.temperature !== undefined ? opts.temperature : 0.7,
            max_tokens: opts.maxTokens || 2048
        };
        if (opts.jsonSchema) {
            body.response_format = {
                type: 'json_schema',
                json_schema: { name: opts.jsonSchema.name, strict: true, schema: opts.jsonSchema.schema }
            };
        } else if (opts.jsonMode) {
            body.response_format = { type: 'json_object' };
        }
        if ((opts.reasoning || 'none') === 'none') {
            body.chat_template_kwargs = { enable_thinking: false };
        }
        body.stop = ['<|im_end|>', '<|endoftext|>', '<|eot_id|>'];

        var url = String(cfg.openaiUrl).replace(/\/+$/, '') + '/chat/completions';
        return fetch(url, {
            method: 'POST',
            headers: {
                'Content-Type': 'application/json',
                'Authorization': 'Bearer ' + (cfg.openaiKey || '')
            },
            body: JSON.stringify(body)
        }).then(function (r) { return r.json(); }).then(function (decoded) {
            if (!decoded || !decoded.choices || !decoded.choices[0]) {
                var msg = decoded && decoded.error && decoded.error.message ? decoded.error.message : 'Resposta no vàlida del motor IA';
                return { ok: false, error: msg };
            }
            var text = stripThink(decoded.choices[0].message.content);
            var usage = { input: 0, output: 0 };
            if (decoded.usage) {
                usage.input = decoded.usage.prompt_tokens || 0;
                usage.output = decoded.usage.completion_tokens || 0;
            }
            return { ok: true, text: text, usage: usage };
        }).catch(function (e) {
            return { ok: false, error: 'Error de connexió amb el motor IA: ' + e.message };
        });
    }

    function geminiComplete(cfg, opts) {
        var model = opts.geminiModel || cfg.geminiModel || 'gemini-3.8-flash';
        var contents = [];
        if (opts.system) {
            contents.push({ role: 'user', parts: [{ text: opts.system }] });
            contents.push({ role: 'model', parts: [{ text: 'Entesos! Estic preparat per ajudar-te.' }] });
        }
        (opts.history || []).forEach(function (t) {
            if (!t || !t.text) return;
            contents.push({ role: t.role === 'user' ? 'user' : 'model', parts: [{ text: t.text }] });
        });

        var userParts = [];
        if (opts.userParts && opts.userParts.length) {
            opts.userParts.forEach(function (p) {
                if (p.text) userParts.push({ text: p.text });
                else if (p.image) userParts.push({ inlineData: { mimeType: p.mime, data: p.image } });
            });
        } else if (opts.prompt) {
            userParts.push({ text: opts.prompt });
        }
        contents.push({ role: 'user', parts: userParts });

        var genConfig = {
            temperature: opts.temperature !== undefined ? opts.temperature : 0.7,
            maxOutputTokens: opts.maxTokens || 2048
        };
        if (opts.jsonMode) genConfig.responseMimeType = 'application/json';
        if (opts.imageOutput) genConfig.responseModalities = ['TEXT', 'IMAGE'];

        var url = 'https://generativelanguage.googleapis.com/v1beta/models/' +
                  model + ':generateContent?key=' + encodeURIComponent(cfg.geminiKey);

        return fetch(url, {
            method: 'POST',
            headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify({ contents: contents, generationConfig: genConfig })
        }).then(function (r) { return r.json(); }).then(function (decoded) {
            if (!decoded || !decoded.candidates || !decoded.candidates[0] || !decoded.candidates[0].content) {
                var msg = decoded && decoded.error && decoded.error.message ? decoded.error.message : 'Resposta no vàlida de Gemini';
                return { ok: false, error: msg };
            }
            var parts = decoded.candidates[0].content.parts || [];
            var textParts = [], images = [];
            parts.forEach(function (p) {
                if (p.text) textParts.push(p.text);
                if (p.inlineData) images.push({ mimeType: p.inlineData.mimeType, data: p.inlineData.data });
            });
            var result = { ok: true, text: textParts.join('\n').trim(), usage: { input: 0, output: 0 } };
            if (decoded.usageMetadata) {
                result.usage.input = decoded.usageMetadata.promptTokenCount || 0;
                result.usage.output = decoded.usageMetadata.candidatesTokenCount || 0;
            }
            if (images.length) result.images = images;
            return result;
        }).catch(function (e) {
            return { ok: false, error: 'Error de connexió amb Gemini: ' + e.message };
        });
    }

    // ── helpers ──────────────────────────────────────────────────────────────

    function jsonResp(obj) {
        return new Response(JSON.stringify(obj), {
            status: 200,
            headers: { 'Content-Type': 'application/json; charset=utf-8' }
        });
    }

    function lsGet(key, fallback) {
        try {
            var raw = localStorage.getItem(key);
            if (!raw) return fallback;
            var v = JSON.parse(raw);
            return (v === null || v === undefined) ? fallback : v;
        } catch (e) { return fallback; }
    }

    function lsSet(key, value) {
        try { localStorage.setItem(key, JSON.stringify(value)); } catch (e) {}
    }

    function fdParam(fd, name) {
        if (!fd || typeof fd.get !== 'function') return null;
        var v = fd.get(name);
        return (v === null || v === undefined) ? null : String(v);
    }

    function nowStamp() {
        var d = new Date();
        function p(n) { return (n < 10 ? '0' : '') + n; }
        return d.getFullYear() + '-' + p(d.getMonth() + 1) + '-' + p(d.getDate()) + ' ' +
               p(d.getHours()) + ':' + p(d.getMinutes()) + ':' + p(d.getSeconds());
    }

    function nextId(items, key) {
        var max = 0;
        items.forEach(function (it) { if (it[key] > max) max = it[key]; });
        return max + 1;
    }

    function readFileAsBase64(file) {
        return new Promise(function (resolve, reject) {
            var reader = new FileReader();
            reader.onload = function () {
                var result = String(reader.result);
                var idx = result.indexOf(',');
                resolve(idx >= 0 ? result.substring(idx + 1) : result);
            };
            reader.onerror = function () { reject(new Error('read error')); };
            reader.readAsDataURL(file);
        });
    }

    function readFileAsText(file, maxChars) {
        return new Promise(function (resolve, reject) {
            var reader = new FileReader();
            reader.onload = function () {
                var t = String(reader.result || '');
                if (maxChars && t.length > maxChars) t = t.substring(0, maxChars) + '\n[... truncated]';
                resolve(t);
            };
            reader.onerror = function () { reject(new Error('read error')); };
            reader.readAsText(file);
        });
    }

    // ═══════════════════════════════════════════════════════════════════════
    // ASK
    // ═══════════════════════════════════════════════════════════════════════

    function handleAskApi(fd) {
        var question = (fdParam(fd, 'question') || '').trim();
        var history = [];
        try { history = JSON.parse(fdParam(fd, 'history') || '[]') || []; } catch (e) {}
        var engine = (fdParam(fd, 'engine') || 'openai').trim();
        var model = (fdParam(fd, 'model') || '').trim();
        var reasoning = (fdParam(fd, 'reasoning') || 'none').trim();

        if (engine === 'minimax') {
            return Promise.resolve(jsonResp({ ok: false, error: 'El motor MiniMax no està disponible en aquesta versió. Configura un motor OpenAI-compatible o Gemini (botó 🤖).' }));
        }
        if (engine !== 'gemini') engine = 'openai';

        var imageGenMode = false;
        if (engine === 'gemini') {
            imageGenMode = (model === 'imagen');
            // Accept any model name; fall back to the configured default when empty
            if (!model || model === 'imagen') model = cfg.geminiModel || 'gemini-3.8-flash';
        }

        var systemMsg = "You are a helpful, knowledgeable AI assistant in a car dashboard app. "
            + "Answer questions on any topic. Keep answers concise but informative. "
            + "Respond in the SAME language as the question. "
            + "If the user speaks Catalan, respond in Catalan. If Spanish, respond in Spanish. "
            + "Be friendly and natural.";
        if (imageGenMode) systemMsg += " Generate images when requested. Be creative and detailed.";

        var file = fd && fd.get ? fd.get('file') : null;
        var userParts = [];
        var pending;

        if (file && file.size > 0 && file.size < 20971520) {
            var mime = file.type || '';
            var isImage = mime.indexOf('image/') === 0;
            var isText = mime.indexOf('text/') === 0 || mime === 'application/json' || mime === 'application/xml';
            if (engine === 'openai') {
                if (isImage) {
                    pending = readFileAsBase64(file).then(function (b64) {
                        userParts.push({ image: b64, mime: mime });
                    });
                } else if (isText) {
                    pending = readFileAsText(file, 102400).then(function (txt) {
                        userParts.push({ text: 'Attached file (' + mime + '):\n' + txt });
                    });
                } else {
                    return Promise.resolve(jsonResp({ ok: false, error: 'El motor OpenAI-compatible només processa imatges i text. Per a PDFs i altres documents, tria el motor Gemini.' }));
                }
            } else {
                pending = readFileAsBase64(file).then(function (b64) {
                    userParts.push({ image: b64, mime: mime });
                });
            }
        } else {
            pending = Promise.resolve();
        }

        return pending.then(function () {
            if (question !== '') userParts.push({ text: question });
            else if (userParts.length === 0) return jsonResp({ ok: false, error: 'Empty question' });
            if (userParts.length && !question) {
                // keep the file-analyse instruction
            } else if (question === '' && userParts.length) {
                userParts.push({ text: 'Analitza aquest arxiu.' });
            }
            if (userParts.length && userParts[userParts.length - 1].text !== question && question === '') {
                // no-op, parts already ordered
            }

            var opts = {
                engine: engine,
                system: userParts.length ? systemMsg + ' The user has attached a file. Analyze it and respond about its contents.' : systemMsg,
                history: history,
                userParts: userParts.length ? userParts : [{ text: question }],
                temperature: 0.7,
                maxTokens: 2048,
                reasoning: reasoning,
                model: engine === 'openai' ? 'qwen' : model
            };
            if (engine === 'gemini') {
                opts.geminiModel = model;
                if (imageGenMode) opts.imageOutput = true;
            }

            return aiComplete(opts).then(function (res) {
                if (!res.ok) return jsonResp({ ok: false, error: res.error });
                var result = { ok: true, answer: res.text, usage: res.usage, model: opts.model };
                if (res.images) result.images = res.images;
                return jsonResp(result);
            });
        });
    }

    // ═══════════════════════════════════════════════════════════════════════
    // TASKS
    // ═══════════════════════════════════════════════════════════════════════

    var TASKS_KEY = 'webcar_tasks';

    function loadTasks() {
        var t = lsGet(TASKS_KEY, []);
        return Array.isArray(t) ? t : [];
    }

    function handleTasksApi(api, fd) {
        var tasks = loadTasks();

        if (api === 'list') return Promise.resolve(jsonResp({ ok: true, tasks: tasks }));

        if (api === 'add') {
            var text = (fdParam(fd, 'text') || '').trim();
            if (!text) return Promise.resolve(jsonResp({ ok: false, error: 'empty' }));
            tasks.push({ id: nextId(tasks, 'id'), text: text, done: false, created: nowStamp() });
            lsSet(TASKS_KEY, tasks);
            return Promise.resolve(jsonResp({ ok: true, tasks: tasks }));
        }
        if (api === 'edit') {
            var id = parseInt(fdParam(fd, 'id'), 10);
            var newText = (fdParam(fd, 'text') || '').trim();
            tasks.forEach(function (t) { if (t.id === id) t.text = newText; });
            lsSet(TASKS_KEY, tasks);
            return Promise.resolve(jsonResp({ ok: true, tasks: tasks }));
        }
        if (api === 'toggle') {
            var tid = parseInt(fdParam(fd, 'id'), 10);
            tasks.forEach(function (t) { if (t.id === tid) t.done = !t.done; });
            lsSet(TASKS_KEY, tasks);
            return Promise.resolve(jsonResp({ ok: true, tasks: tasks }));
        }
        if (api === 'delete') {
            var did = parseInt(fdParam(fd, 'id'), 10);
            var nw = tasks.filter(function (t) { return t.id !== did; });
            lsSet(TASKS_KEY, nw);
            return Promise.resolve(jsonResp({ ok: true, tasks: nw }));
        }
        if (api === 'move') {
            var mid = parseInt(fdParam(fd, 'id'), 10);
            var dir = fdParam(fd, 'dir');
            var idx = -1;
            tasks.forEach(function (t, i) { if (t.id === mid) idx = i; });
            if (idx >= 0) {
                var item = tasks[idx];
                tasks.splice(idx, 1);
                if (dir === 'top') tasks.unshift(item);
                else if (dir === 'bottom') tasks.push(item);
                else if (dir === 'up' && idx > 0) tasks.splice(idx - 1, 0, item);
                else if (dir === 'down') tasks.splice(idx, 0, item);
                else tasks.splice(idx, 0, item);
                lsSet(TASKS_KEY, tasks);
            }
            return Promise.resolve(jsonResp({ ok: true, tasks: tasks }));
        }
        if (api === 'restore') {
            var raw = fdParam(fd, 'tasks');
            try {
                var restored = JSON.parse(raw);
                if (Array.isArray(restored)) {
                    lsSet(TASKS_KEY, restored);
                    return Promise.resolve(jsonResp({ ok: true, tasks: restored }));
                }
            } catch (e) {}
            return Promise.resolve(jsonResp({ ok: false, error: 'Invalid tasks data' }));
        }
        if (api === 'cleardone') {
            var nd = tasks.filter(function (t) { return !t.done; });
            lsSet(TASKS_KEY, nd);
            return Promise.resolve(jsonResp({ ok: true, tasks: nd }));
        }
        if (api === 'ai') return handleTasksAi(fd);
        return Promise.resolve(jsonResp({ ok: false, error: 'Unknown API' }));
    }

    function handleTasksAi(fd) {
        var transcript = (fdParam(fd, 'transcript') || '').trim();
        var chatHistory = [];
        try {
            var h = JSON.parse(fdParam(fd, 'history') || '[]');
            if (Array.isArray(h)) chatHistory = h.slice(-6);
        } catch (e) {}
        var engine = (fdParam(fd, 'engine') || 'openai').trim();
        var reasoning = (fdParam(fd, 'reasoning') || 'none').trim();

        var tasks = loadTasks();
        var tasksSummary = tasks.map(function (t, i) {
            return { num: i + 1, id: t.id, text: t.text, done: !!t.done };
        });

        var systemPrompt = "You are a task management assistant. The user gives voice commands to manage their task list. "
            + "Current tasks (JSON): " + JSON.stringify(tasksSummary) + "\n\n"
            + "Each task has a visible number (num) shown to the user and an internal id. "
            + "The user may refer to tasks by their NUMBER (e.g. 'delete number 3', 'modify the 2nd one') or by description. "
            + "Always use the 'id' field in your actions, NOT the 'num'.\n\n"
            + "Interpret the user's command and return ONLY a JSON array of actions. Each action is an object with:\n"
            + "- {\"action\":\"add\", \"text\":\"task text\", \"position\":\"first|last|<number>\"}\n"
            + "  POSITION RULES for add:\n"
            + "  - If the user just dictates a task without specifying where (no 'al final', 'després de', 'entre'), use \"position\":\"first\" (add at the top).\n"
            + "  - If the user says 'al final' (at the end), use \"position\":\"last\".\n"
            + "  - If the user says 'després de la N' or 'after N', use \"position\": N (the task number after which to insert).\n"
            + "  - If the user says 'entre la X i la Y' or 'between X and Y', use \"position\": X (insert after task X).\n"
            + "  - Default is \"first\" when no placement is mentioned.\n"
            + "- {\"action\":\"delete\", \"id\": <task_id>}\n"
            + "- {\"action\":\"edit\", \"id\": <task_id>, \"text\":\"new text\"}\n"
            + "- {\"action\":\"toggle\", \"id\": <task_id>}  — Use for: 'mark done', 'mark not done', 'check', 'uncheck', 'marca com a feta', 'marca com a no feta', 'desmarca'. Toggle flips the current done state.\n"
            + "- {\"action\":\"move\", \"id\": <task_id>, \"dir\":\"top|bottom|up|down\"}\n"
            + "- {\"action\":\"speak\", \"text\":\"confirmation message to read aloud to the user\"}\n\n"
            + "ALWAYS include a \"speak\" action at the end with a brief confirmation in the SAME language the user used.\n"
            + "If the user asks a QUESTION about their tasks (e.g. 'how many tasks do I have?', 'which ones are done?', "
            + "'what's task 3?', 'do I have anything about shopping?', 'quantes tasques tinc?', 'quines estan pendents?'), "
            + "do NOT add/delete/edit any task. Just return a single \"speak\" action with a helpful answer based on the current tasks JSON above.\n"
            + "If no matching task is found for delete/edit/move, return [{\"action\":\"speak\",\"text\":\"<message explaining task not found>\"}].\n"
            + "Match tasks by number first, then by fuzzy meaning.\n"
            + "The conversation history contains PREVIOUS commands and confirmations only — never treat them as new commands. "
            + "Always act on the CURRENT 'User command' at the end. If the current command is a modification request, perform the modification, not a repeat of a previous one.";

        var histNorm = [];
        chatHistory.forEach(function (turn) {
            if (!turn || !turn.text) return;
            histNorm.push({ role: turn.role === 'user' ? 'user' : 'model', text: turn.text });
        });

        var actionsSchema = {
            type: 'object',
            properties: {
                actions: {
                    type: 'array',
                    items: {
                        type: 'object',
                        properties: {
                            action: { type: 'string', enum: ['add', 'delete', 'edit', 'toggle', 'move', 'speak'] },
                            text: { type: ['string', 'null'] },
                            id: { type: ['integer', 'null'] },
                            position: { type: ['string', 'integer', 'null'] },
                            dir: { type: ['string', 'null'] }
                        },
                        required: ['action'],
                        additionalProperties: false
                    }
                }
            },
            required: ['actions'],
            additionalProperties: false
        };

        return aiComplete({
            engine: engine,
            system: systemPrompt,
            history: histNorm,
            prompt: 'User command: ' + transcript,
            temperature: 0.1,
            maxTokens: 1024,
            jsonSchema: { name: 'task_actions', schema: actionsSchema },
            reasoning: reasoning
        }).then(function (res) {
            if (!res.ok) return jsonResp({ ok: false, error: res.error });

            var aiText = res.text;
            aiText = aiText.replace(/^```(?:json)?\s*/i, '').replace(/\s*```$/, '');

            var decoded;
            try { decoded = JSON.parse(aiText); } catch (e) { decoded = null; }
            if (decoded && Array.isArray(decoded.actions)) decoded = decoded.actions;
            if (!decoded || !Array.isArray(decoded) || !(decoded.length && typeof decoded[0] === 'object')) {
                var s = aiText.indexOf('['), e2 = aiText.lastIndexOf(']');
                if (s !== -1 && e2 > s) {
                    try { decoded = JSON.parse(aiText.substring(s, e2 + 1)); } catch (e3) { decoded = null; }
                }
            }
            if (!Array.isArray(decoded)) {
                return jsonResp({ ok: false, error: 'AI returned invalid JSON', raw: res.text });
            }
            var actions = decoded;

            var tasksBefore = JSON.parse(JSON.stringify(tasks));
            var speakMessages = [];

            actions.forEach(function (act) {
                if (!act || !act.action) return;
                if (act.action === 'add' && act.text) {
                    var newTask = { id: nextId(tasks, 'id'), text: act.text, done: false, created: nowStamp() };
                    var pos = act.position !== undefined ? act.position : 'first';
                    if (pos === 'last') tasks.push(newTask);
                    else if (pos === 'first') tasks.unshift(newTask);
                    else {
                        var insertIdx = parseInt(pos, 10);
                        if (insertIdx >= 0 && insertIdx <= tasks.length) tasks.splice(insertIdx, 0, newTask);
                        else tasks.push(newTask);
                    }
                } else if (act.action === 'delete' && act.id !== undefined) {
                    tasks = tasks.filter(function (t) { return t.id !== act.id; });
                } else if (act.action === 'edit' && act.id !== undefined && act.text !== undefined) {
                    tasks.forEach(function (t) { if (t.id === act.id) t.text = act.text; });
                } else if (act.action === 'toggle' && act.id !== undefined) {
                    tasks.forEach(function (t) { if (t.id === act.id) t.done = !t.done; });
                } else if (act.action === 'move' && act.id !== undefined && act.dir) {
                    var idx = -1;
                    tasks.forEach(function (t, i) { if (t.id === act.id) idx = i; });
                    if (idx >= 0) {
                        var item = tasks[idx];
                        tasks.splice(idx, 1);
                        if (act.dir === 'top') tasks.unshift(item);
                        else if (act.dir === 'bottom') tasks.push(item);
                        else if (act.dir === 'up' && idx > 0) tasks.splice(idx - 1, 0, item);
                        else if (act.dir === 'down') tasks.splice(idx, 0, item);
                        else tasks.splice(idx, 0, item);
                    }
                } else if (act.action === 'speak' && act.text) {
                    speakMessages.push(act.text);
                }
            });

            lsSet(TASKS_KEY, tasks);

            var actionTypes = [];
            var destructive = false;
            actions.forEach(function (act) {
                if (act && act.action && act.action !== 'speak') {
                    actionTypes.push(act.action);
                    if (act.action === 'delete' || act.action === 'edit' || act.action === 'toggle') destructive = true;
                }
            });

            var result = {
                ok: true,
                tasks: tasks,
                actions: actions,
                speak: speakMessages.join('. '),
                aiRaw: res.text,
                usage: res.usage,
                actionTypes: actionTypes
            };
            if (destructive) result.prevTasks = tasksBefore;
            return jsonResp(result);
        });
    }

    // ═══════════════════════════════════════════════════════════════════════
    // QUIZ
    // ═══════════════════════════════════════════════════════════════════════

    var QUIZ_STATS_KEY = 'webcar_quiz_stats';
    var QUIZ_HISTORY_KEY = 'webcar_quiz_history';

    var QUIZ_TOPICS = [
        'quantum physics phenomena', 'organic chemistry compounds', 'human anatomy organs',
        'genetics and DNA', 'microbiology and viruses', 'astronomy black holes',
        'marine biology deep sea', 'volcanic geology', 'meteorology weather systems',
        'nuclear physics', 'botany plant species', 'neuroscience brain functions',
        'thermodynamics laws', 'optics and light', 'paleontology dinosaurs',
        'evolution theory milestones', 'periodic table elements', 'electromagnetic waves',
        'cryptography history', 'artificial intelligence milestones', 'space exploration missions',
        'renewable energy technologies', 'nanotechnology applications', 'robotics history',
        'computer science algorithms', 'programming languages history', 'internet history milestones',
        'famous scientific experiments', 'Nobel Prize winners in science', 'medical discoveries',
        'epidemiology famous pandemics', 'pharmaceutical history', 'veterinary science',
        'materials science', 'acoustics and sound', 'fluid dynamics',
        'ancient Egyptian civilization', 'Roman Empire events', 'ancient Greek city-states',
        'Medieval European kingdoms', 'Renaissance period artists', 'French Revolution events',
        'American Civil War battles', 'World War I campaigns', 'World War II Pacific theater',
        'Cold War espionage', 'Viking age explorations', 'Aztec civilization',
        'Inca Empire achievements', 'Ottoman Empire expansion', 'Mongol Empire conquests',
        'Chinese dynasties', 'Japanese Edo period', 'Indian Mughal Empire',
        'African kingdoms and empires', 'Mesopotamian civilization', 'Phoenician traders',
        'Byzantine Empire', 'Spanish conquistadors', 'Age of Enlightenment thinkers',
        'Industrial Revolution inventions', 'Russian Revolution events', 'Korean War',
        'Vietnam War events', 'ancient Persian Empire', 'Mayan civilization calendar',
        'colonial era Africa', 'Silk Road trade history', 'piracy golden age Caribbean',
        'ancient Olympic Games', 'fall of the Berlin Wall', 'apartheid South Africa',
        'capital cities of Africa', 'rivers of Asia', 'European mountain ranges',
        'Pacific island nations', 'deserts of the world', 'lakes and inland seas',
        'South American landmarks', 'Caribbean islands', 'Central Asian countries',
        'Scandinavian geography', 'Oceania geography', 'Mediterranean islands',
        'volcanic islands', 'longest rivers world', 'highest mountains per continent',
        'world straits and channels', 'famous bridges worldwide', 'national parks worldwide',
        'UNESCO World Heritage Sites', 'world time zones', 'tectonic plates boundaries',
        'world ocean currents', 'fjords and glaciers', 'world archipelagos',
        'landlocked countries', 'microstate nations', 'disputed territories',
        'FIFA World Cup history', 'Olympic Games records', 'Formula 1 racing history',
        'tennis Grand Slam records', 'NBA basketball legends', 'cricket World Cup',
        'rugby union history', 'Tour de France cycling', 'boxing heavyweight champions',
        'swimming world records', 'athletics sprinting legends', 'golf major championships',
        'baseball MLB history', 'ice hockey NHL records', 'MotoGP racing',
        'skiing alpine events', 'martial arts disciplines', 'esports tournaments',
        'Paralympics achievements', 'sailing regattas', 'extreme sports records',
        'wrestling history', 'volleyball world championships', 'handball in Europe',
        'classical music composers 18th century', 'jazz music legends',
        'rock and roll 1960s bands', 'hip hop music pioneers', 'electronic music genres',
        'Latin music artists', 'opera famous works', 'punk rock movement',
        'K-pop global influence', 'Afrobeat music origins', 'reggae and Bob Marley era',
        'blues music Mississippi delta', 'country music Nashville', 'Motown record label',
        'grunge Seattle scene', 'bossa nova Brazil', 'flamenco music Spain',
        'musical instruments origins', 'famous music festivals history',
        'one-hit wonders pop music', 'film soundtracks iconic', 'Eurovision Song Contest',
        'music theory basics', 'famous concert venues', 'protest songs history',
        'Oscar Best Picture winners', 'Hitchcock thriller films', 'Pixar animated movies',
        'Marvel Cinematic Universe', 'Japanese anime classics', 'French New Wave cinema',
        'Italian neorealism films', 'Bollywood blockbusters', 'horror movies classics',
        'science fiction landmark films', 'documentary filmmakers', 'silent film era',
        'famous movie quotes', 'film noir genre', 'Quentin Tarantino filmography',
        'Steven Spielberg movies', 'TV series cultural impact', 'streaming era TV shows',
        'comedy films 1980s', 'war movies classic', 'western movies golden age',
        'movie special effects history', 'famous movie directors European',
        'Shakespeare plays and sonnets', 'Russian literature Dostoevsky Tolstoy',
        'Latin American magical realism', 'Victorian era novels',
        'ancient Greek philosophy texts', 'Japanese literature Murakami',
        'science fiction classic novels', 'poetry Romantic period',
        'Nobel Prize Literature winners', 'detective fiction Agatha Christie',
        'children literature classic books', 'dystopian novels',
        'American Beat generation', 'French existentialism Sartre Camus',
        'African literature Achebe Soyinka', 'graphic novels and comics history',
        'mythology Norse legends', 'mythology Greek heroes', 'mythology Egyptian gods',
        'Arthurian legend stories', 'Arabian Nights tales', 'fairy tales Brothers Grimm',
        'epic poems Iliad Odyssey', 'modern fantasy Tolkien',
        'endangered species conservation', 'deep ocean creatures', 'bird migration patterns',
        'big cats in the wild', 'insect world record holders', 'coral reef ecosystems',
        'arctic wildlife adaptations', 'rainforest biodiversity', 'venomous animals',
        'animal intelligence studies', 'extinct animals last 500 years',
        'symbiosis in nature', 'animal camouflage techniques', 'nocturnal animals',
        'freshwater fish species', 'primates behavior and species',
        'reptiles and amphibians', 'fungi and mushroom world', 'world trees record holders',
        'world cuisine origins', 'wine regions and varieties', 'coffee culture worldwide',
        'chocolate history and production', 'spices trade and origins', 'cheese varieties Europe',
        'sushi and Japanese cuisine', 'Italian pasta types origins', 'Mexican cuisine history',
        'Indian curry regional dishes', 'French cuisine techniques', 'beer brewing traditions',
        'tea ceremony and types', 'famous restaurants world', 'fermented foods worldwide',
        'street food world capitals', 'Michelin star history', 'cocktail mixology classics',
        'Impressionism painters', 'Baroque art and architecture', 'Art Deco style buildings',
        'Gothic cathedrals Europe', 'modern art movements Picasso', 'street art Banksy graffiti',
        'photography pioneers', 'sculpture masterpieces', 'ancient Roman architecture',
        'skyscrapers tallest buildings', 'famous museums worldwide', 'surrealism Dali Magritte',
        'Pop Art Warhol Lichtenstein', 'Renaissance architecture Brunelleschi',
        'Art Nouveau Gaudi', 'Bauhaus design movement', 'Islamic art and calligraphy',
        'Japanese ukiyo-e prints', 'origami paper art', 'ancient Greek sculpture',
        'printing press impact', 'telephone invention history', 'television development',
        'airplane first flights', 'automobile pioneers', 'penicillin discovery antibiotics',
        'vaccination history Jenner Pasteur', 'electricity pioneers Tesla Edison',
        'radio communication Marconi', 'nuclear energy discovery', 'GPS technology development',
        'World Wide Web creation', 'smartphone evolution', 'steam engine revolution',
        'photography invention daguerreotype', 'radar development', 'microscope invention history',
        'board games classic origins', 'video games history milestones',
        'fashion designers iconic', 'famous heists in history', 'conspiracy theories debunked',
        'urban legends worldwide', 'world records Guinness quirky', 'flags of the world',
        'currencies and money history', 'famous speeches in history', 'space race milestones',
        'famous shipwrecks Titanic', 'exploration age discoverers', 'languages of the world',
        'sign language history', 'Braille invention', 'famous libraries and archives',
        'calendar systems worldwide', 'measuring systems metric imperial', 'famous hoaxes history',
        'circus and carnival history', 'magic illusions famous magicians',
        'world religions origins', 'Olympic symbols and traditions', 'famous assassinations history',
        'Nobel Peace Prize notable winners', 'United Nations history', 'human rights milestones',
        'famous prisons Alcatraz', 'archaeological discoveries recent',
        'underwater archaeology', 'famous volcanoes eruptions', 'earthquake history major',
        'tsunami events historical', 'meteor impacts Earth history', 'ice ages history',
        'Catalan culture and history', 'Spanish civil war', 'European Union formation',
        'cryptocurrency Bitcoin origins', 'social media platform history'
    ];

    var QUIZ_STYLES = [
        'a factual question asking "which", "what", or "who"',
        'a "true or false style" question with 4 answer options where only one is correct',
        'a question about a specific date, year, or number',
        'a question asking to identify something from a description',
        'a "which of these" question comparing similar things',
        'a cause-and-effect question',
        'a question about a famous person related to the topic',
        'a question about a specific place or location related to the topic',
        'a fill-in-the-blank style question'
    ];

    function handleQuizApi(api, params, fd) {
        if (api === 'stats') {
            var stats = lsGet(QUIZ_STATS_KEY, { correct: 0, wrong: 0, streak: 0, best_streak: 0 });
            return Promise.resolve(jsonResp({ ok: true, stats: stats }));
        }
        if (api === 'answer') {
            var isCorrect = fdParam(fd, 'correct') === '1';
            var st = lsGet(QUIZ_STATS_KEY, { correct: 0, wrong: 0, streak: 0, best_streak: 0 });
            if (isCorrect) {
                st.correct++; st.streak++;
                if (st.streak > st.best_streak) st.best_streak = st.streak;
            } else {
                st.wrong++; st.streak = 0;
            }
            lsSet(QUIZ_STATS_KEY, st);
            return Promise.resolve(jsonResp({ ok: true, stats: st }));
        }
        if (api === 'reset') {
            var empty = { correct: 0, wrong: 0, streak: 0, best_streak: 0 };
            lsSet(QUIZ_STATS_KEY, empty);
            return Promise.resolve(jsonResp({ ok: true, stats: empty }));
        }
        if (api === 'question') return handleQuizQuestion(params, fd);
        return Promise.resolve(jsonResp({ ok: false, error: 'Unknown API endpoint' }));
    }

    function handleQuizQuestion(params, fd) {
        var lang = params.lang || (fd ? fdParam(fd, 'lang') : null) || 'ca';
        var engine = params.engine || (fd ? fdParam(fd, 'engine') : null) || 'openai';
        var reasoning = params.reasoning || (fd ? fdParam(fd, 'reasoning') : null) || 'none';

        var langNames = { ca: 'Catalan', es: 'Spanish', en: 'English', fr: 'French', de: 'German', it: 'Italian', pt: 'Portuguese' };
        var langName = langNames[lang] || 'Catalan';

        var topic = QUIZ_TOPICS[Math.floor(Math.random() * QUIZ_TOPICS.length)];
        var difficulties = ['easy', 'medium', 'hard'];
        var difficulty = difficulties[Math.floor(Math.random() * difficulties.length)];
        var style = QUIZ_STYLES[Math.floor(Math.random() * QUIZ_STYLES.length)];
        var seed = 1000 + Math.floor(Math.random() * 999000);

        var recent = lsGet(QUIZ_HISTORY_KEY, []);
        var recentSlice = recent.slice(-30);
        var avoidText = '';
        if (recentSlice.length) {
            avoidText = '\n\nIMPORTANT - These questions have ALREADY been asked recently. You MUST generate a COMPLETELY DIFFERENT question:\n';
            recentSlice.forEach(function (q) { avoidText += '- ' + q + '\n'; });
        }

        var prompt = 'You are a trivia question generator. Seed: ' + seed + '\n\n'
            + 'Generate ' + style + ' about: "' + topic + '".\n'
            + 'Difficulty: ' + difficulty + '. Language: ' + langName + '.\n\n'
            + 'Return ONLY a JSON object:\n'
            + '{"question": "...", "answers": ["correct", "wrong1", "wrong2", "wrong3"], "explanation": "brief explanation"}\n\n'
            + 'RULES:\n'
            + '- answers[0] MUST be the correct answer\n'
            + '- All 4 answers must be plausible, similar in length\n'
            + '- Be CREATIVE and SPECIFIC — ask about obscure or surprising facts, not the most obvious ones\n'
            + '- Vary the question phrasing — don\'t always start with the same words\n'
            + '- The question must be factually accurate and verifiable\n'
            + '- Concise text (suitable for a car display)\n'
            + '- Do NOT repeat common trivia — aim for unique, lesser-known facts\n'
            + '- Return ONLY JSON, no markdown'
            + avoidText;

        return aiComplete({
            engine: engine,
            prompt: prompt,
            temperature: 1.2,
            maxTokens: 2048,
            jsonMode: true,
            reasoning: reasoning
        }).then(function (res) {
            if (!res.ok) return jsonResp({ ok: false, error: res.error });

            var aiText = res.text;
            aiText = aiText.replace(/^\uFEFF/, '');
            aiText = aiText.replace(/^```[a-z]*\s*/is, '').replace(/\s*```\s*$/s, '');
            aiText = aiText.trim();

            var js = aiText.indexOf('{'), je = aiText.lastIndexOf('}');
            if (js !== -1 && je > js) aiText = aiText.substring(js, je + 1);
            aiText = aiText.replace(/,\s*([\}\]])/g, '$1');

            var qData;
            try { qData = JSON.parse(aiText); } catch (e) { qData = null; }

            if (!qData || !qData.question || !qData.answers || qData.answers.length < 4) {
                return jsonResp({ ok: false, error: 'AI format invalid', raw: aiText });
            }

            var correctAnswer = qData.answers[0];
            var answers = qData.answers.slice();
            for (var i = answers.length - 1; i > 0; i--) {
                var j = Math.floor(Math.random() * (i + 1));
                var tmp = answers[i]; answers[i] = answers[j]; answers[j] = tmp;
            }
            var correctIndex = answers.indexOf(correctAnswer);

            // history
            var hist = lsGet(QUIZ_HISTORY_KEY, []);
            hist.push(qData.question);
            if (hist.length > 200) hist = hist.slice(hist.length - 200);
            lsSet(QUIZ_HISTORY_KEY, hist);

            return jsonResp({
                ok: true,
                question: qData.question,
                answers: answers,
                correct: correctIndex,
                explanation: qData.explanation || '',
                tokens: { input: res.usage.input, output: res.usage.output }
            });
        });
    }

    // ═══════════════════════════════════════════════════════════════════════
    // NEWS
    // ═══════════════════════════════════════════════════════════════════════

    var NEWS_CACHE_NAME = 'webcar-news-cache';
    var NEWS_CACHE_SECONDS = 600;

    var RSS_SOURCES = [
        { name: 'CCMA',         url: 'https://www.ccma.cat/catmedia/rss/324/', lang: 'ca', cat: 'General' },
        { name: 'Ara.cat',      url: 'https://www.ara.cat/rss/', lang: 'ca', cat: 'General' },
        { name: 'Vilaweb',      url: 'https://www.vilaweb.cat/feed/', lang: 'ca', cat: 'General' },
        { name: 'NacióDigital', url: 'https://www.naciodigital.cat/rss', lang: 'ca', cat: 'General' },
        { name: 'El País',      url: 'https://feeds.elpais.com/mrss-s/pages/ep/site/elpais.com/portada', lang: 'es', cat: 'General' },
        { name: 'RTVE',         url: 'https://www.rtve.es/rss/portal.shtml', lang: 'es', cat: 'General' },
        { name: 'BBC World',    url: 'https://feeds.bbci.co.uk/news/world/rss.xml', lang: 'en', cat: 'World' },
        { name: 'Ars Technica', url: 'https://feeds.arstechnica.com/arstechnica/index', lang: 'en', cat: 'Tech' }
    ];

    var CORS_PROXY = 'https://api.allorigins.win/raw?url=';
    var RSS2JSON_API = 'https://api.rss2json.com/v1/api.json?rss_url=';
    var SOURCE_TIMEOUT_MS = 15000;

    function fetchWithTimeout(url, ms) {
        var ctrl = new AbortController();
        var timer = setTimeout(function () { ctrl.abort(); }, ms || SOURCE_TIMEOUT_MS);
        return fetch(url, { signal: ctrl.signal }).then(function (r) {
            clearTimeout(timer);
            return r;
        }).catch(function (e) {
            clearTimeout(timer);
            throw e;
        });
    }

    function fetchViaProxy(url) {
        return fetchWithTimeout(CORS_PROXY + encodeURIComponent(url)).then(function (r) {
            if (!r.ok) throw new Error('HTTP ' + r.status);
            return r.text();
        });
    }

    // Primary: rss2json (fast, free, CORS-friendly). Fallback: raw XML via proxy.
    function fetchSourceItems(src) {
        return fetchWithTimeout(RSS2JSON_API + encodeURIComponent(src.url))
            .then(function (r) { return r.json(); })
            .then(function (data) {
                if (!data || data.status !== 'ok' || !data.items) throw new Error('rss2json failed');
                return data.items.slice(0, 6).map(function (it) {
                    return {
                        title: (it.title || '').trim(),
                        link: it.link || '',
                        desc: (it.description || '').replace(/<[^>]*>/g, '').trim().substring(0, 200),
                        date: it.pubDate || '',
                        source: src.name,
                        image: it.thumbnail || it.enclosure_link || ''
                    };
                }).filter(function (it) { return it.title && it.link; });
            })
            .catch(function () {
                // Fallback: raw XML through the CORS proxy
                return fetchViaProxy(src.url).then(function (xml) {
                    return parseRss(xml, src.name, 6);
                });
            });
    }

    function parseRss(xml, sourceName, maxItems) {
        var items = [];
        if (!xml) return items;
        var doc;
        try {
            var parser = new DOMParser();
            doc = parser.parseFromString(xml, 'text/xml');
            if (doc.getElementsByTagName('parsererror').length) return items;
        } catch (e) { return items; }

        function textOf(parent, tag) {
            var els = parent.getElementsByTagName(tag);
            return els.length ? (els[0].textContent || '').trim() : '';
        }

        var rssItems = doc.getElementsByTagName('item');
        if (rssItems.length) {
            for (var i = 0; i < rssItems.length && items.length < maxItems; i++) {
                var it = rssItems[i];
                var title = textOf(it, 'title');
                var link = textOf(it, 'link');
                var desc = (it.getElementsByTagName('description').length
                    ? it.getElementsByTagName('description')[0].textContent.replace(/<[^>]*>/g, '').trim() : '');
                var date = textOf(it, 'pubDate');
                var image = '';
                var enc = it.getElementsByTagName('enclosure');
                for (var e = 0; e < enc.length; e++) {
                    var t = enc[e].getAttribute('type') || '';
                    if (t.indexOf('image') !== -1) { image = enc[e].getAttribute('url') || ''; break; }
                }
                if (!image) {
                    var media = it.getElementsByTagName('media:content');
                    if (media.length) image = media[0].getAttribute('url') || '';
                    if (!image) {
                        var thumb = it.getElementsByTagName('media:thumbnail');
                        if (thumb.length) image = thumb[0].getAttribute('url') || '';
                    }
                }
                if (title && link) {
                    items.push({
                        title: title, link: link,
                        desc: desc.substring(0, 200), date: date,
                        source: sourceName, image: image
                    });
                }
            }
            return items;
        }

        // Atom
        var entries = doc.getElementsByTagName('entry');
        for (var k = 0; k < entries.length && items.length < maxItems; k++) {
            var en = entries[k];
            var eTitle = textOf(en, 'title');
            var eLink = '';
            var links = en.getElementsByTagName('link');
            if (links.length) eLink = links[0].getAttribute('href') || links[0].textContent || '';
            var eDesc = '';
            var sums = en.getElementsByTagName('summary');
            if (sums.length) eDesc = (sums[0].textContent || '').replace(/<[^>]*>/g, '').trim();
            var eDate = textOf(en, 'updated');
            if (eTitle && eLink) {
                items.push({
                    title: eTitle, link: eLink,
                    desc: eDesc.substring(0, 200), date: eDate,
                    source: sourceName, image: ''
                });
            }
        }
        return items;
    }

    function titleKey(title) {
        return String(title).toLowerCase().replace(/[^a-z0-9 ]/g, '').replace(/\s+/g, ' ').trim();
    }

    function tokenSimilarity(a, b) {
        // Jaccard over word tokens (approximation of PHP similar_text)
        var sa = a.split(' ').filter(Boolean), sb = b.split(' ').filter(Boolean);
        if (!sa.length || !sb.length) return 0;
        var setB = {};
        sb.forEach(function (w) { setB[w] = true; });
        var inter = 0, setA = {};
        sa.forEach(function (w) { if (!setA[w]) { setA[w] = true; if (setB[w]) inter++; } });
        var union = Object.keys(setA).length + Object.keys(setB).length - inter;
        return union ? (inter / union) * 100 : 0;
    }

    function fetchAllNews() {
        // Fetch all sources in parallel (each with its own timeout)
        return Promise.all(RSS_SOURCES.map(function (src) {
            return fetchSourceItems(src)
                .then(function (items) {
                    return items.map(function (item) {
                        item.lang = src.lang;
                        item.cat = src.cat;
                        return item;
                    });
                })
                .catch(function () { return []; });
        })).then(function (perSource) {
            var results = [];
            perSource.forEach(function (items) { results = results.concat(items); });
            // Sort by date desc
            results.sort(function (a, b) {
                var ta = a.date ? Date.parse(a.date) : 0;
                var tb = b.date ? Date.parse(b.date) : 0;
                if (isNaN(ta)) ta = 0;
                if (isNaN(tb)) tb = 0;
                return tb - ta;
            });
            // Deduplicate
            var seen = [], out = [];
            results.forEach(function (item) {
                var key = titleKey(item.title);
                var dominated = false;
                for (var i = 0; i < seen.length; i++) {
                    if (tokenSimilarity(key, seen[i]) > 70) { dominated = true; break; }
                }
                if (!dominated) { seen.push(key); out.push(item); }
            });
            return out.slice(0, 40);
        });
    }

    function handleNewsApi(params) {
        var forceRefresh = params.refresh === '1';

        if (!forceRefresh && window.caches) {
            return caches.open(NEWS_CACHE_NAME).then(function (cache) {
                return cache.match('news').then(function (hit) {
                    if (hit) {
                        var ts = hit.headers.get('x-cached-at');
                        if (ts && (Date.now() - parseInt(ts, 10)) < NEWS_CACHE_SECONDS * 1000) {
                            return hit.json().then(function (data) {
                                data.cached = true;
                                return jsonResp(data);
                            });
                        }
                    }
                    return fetchAllNews().then(function (news) {
                        if (window.caches && news.length) {
                            var resp = new Response(JSON.stringify({ ok: true, news: news, cached: false }), {
                                headers: { 'Content-Type': 'application/json', 'x-cached-at': String(Date.now()) }
                            });
                            cache.put('news', resp.clone());
                        }
                        return jsonResp({ ok: true, news: news, cached: false });
                    });
                });
            }).catch(function () {
                return fetchAllNews().then(function (news) {
                    return jsonResp({ ok: true, news: news, cached: false });
                });
            });
        }

        return fetchAllNews().then(function (news) {
            // Also refresh the cache on forced refreshes (only non-empty results)
            if (window.caches && news.length) {
                caches.open(NEWS_CACHE_NAME).then(function (cache) {
                    var resp = new Response(JSON.stringify({ ok: true, news: news, cached: false }), {
                        headers: { 'Content-Type': 'application/json', 'x-cached-at': String(Date.now()) }
                    });
                    cache.put('news', resp);
                }).catch(function () {});
            }
            return jsonResp({ ok: true, news: news, cached: false });
        });
    }

    function handleNewsSummarize(fd) {
        var raw = fdParam(fd, 'data') || '';
        var input;
        try { input = JSON.parse(raw); } catch (e) { input = null; }
        if (!input || !input.headlines) {
            return Promise.resolve(jsonResp({ ok: false, error: 'Missing headlines' }));
        }
        var headlines = input.headlines;
        var lang = input.lang || 'ca';
        var engine = (fdParam(fd, 'engine') || 'openai').trim();
        var reasoning = (fdParam(fd, 'reasoning') || 'none').trim();

        var langNames = { ca: 'Catalan', es: 'Spanish', en: 'English' };
        var langName = langNames[lang] || 'Catalan';

        var prompt = "You are a professional news radio anchor. Read these news headlines as a brief, natural-sounding news bulletin.\n\n"
            + "Language: " + langName + "\n"
            + "Style: Conversational but informative, as if reading on a car radio. Use transitions between news items.\n"
            + "Length: Keep it concise — about 2-3 sentences per news item maximum.\n"
            + "Start with a brief greeting like a radio news intro.\n\n"
            + "Headlines to read:\n";
        headlines.forEach(function (h, idx) {
            prompt += (idx + 1) + '. [' + h.source + '] ' + h.title;
            if (h.desc) prompt += ' — ' + h.desc;
            prompt += '\n';
        });
        prompt += '\nReturn ONLY the text to be read aloud (plain text, no markdown, no bullet points).';

        return aiComplete({
            engine: engine,
            prompt: prompt,
            temperature: 0.7,
            maxTokens: 4096,
            reasoning: reasoning
        }).then(function (res) {
            if (!res.ok) return jsonResp({ ok: false, error: res.error });
            return jsonResp({
                ok: true,
                text: res.text,
                tokens: { input: res.usage.input, output: res.usage.output }
            });
        });
    }

    // ═══════════════════════════════════════════════════════════════════════
    // PAINT
    // ═══════════════════════════════════════════════════════════════════════

    var PAINT_STYLE_PROMPTS = {
        'photorealistic': "Generate a photorealistic, high-resolution photograph based on this rough hand-drawn sketch. The result must look like a real photo taken with a professional camera — natural lighting, realistic textures, depth of field, and lifelike colors. ",
        'illustration': "Generate a polished, detailed, high-quality digital illustration based on this rough hand-drawn sketch. Make it look professional, colorful, and visually appealing, as if created by a professional digital artist. ",
        'cartoon': "Generate a fun, vibrant cartoon-style image based on this rough hand-drawn sketch. Use bold outlines, bright saturated colors, exaggerated proportions, and a playful cartoon aesthetic. ",
        'watercolor': "Generate a beautiful watercolor painting based on this rough hand-drawn sketch. Use soft, flowing watercolor washes, subtle color blending, visible paper texture, and an elegant artistic feel. ",
        'oilpainting': "Generate a rich oil painting based on this rough hand-drawn sketch. Use thick, textured brushstrokes, deep vibrant colors, dramatic lighting, and the classic look of a traditional oil painting on canvas. ",
        'pixelart': "Generate a pixel art image based on this rough hand-drawn sketch. Use a clear pixel grid, limited color palette, clean pixel placement, and the retro aesthetic of classic video game art. ",
        'anime': "Generate a high-quality anime/manga-style illustration based on this rough hand-drawn sketch. Use the distinctive anime aesthetic: large expressive eyes, clean linework, cel-shading, vibrant colors, and dynamic composition. ",
        'sketch': "Generate a refined, professional pencil sketch based on this rough hand-drawn sketch. Use clean pencil strokes, cross-hatching for shading, and fine detail as if drawn by a skilled traditional artist on paper. ",
        '3d': "Generate a 3D rendered image based on this rough hand-drawn sketch. Make it look like a professional 3D render with realistic materials, global illumination, smooth surfaces, and studio-quality lighting. "
    };

    function handlePaintApi(api, fd) {
        if (api === 'email') {
            return Promise.resolve(jsonResp({
                ok: false,
                error: "L'enviament per email no està disponible en aquesta versió. Fes servir Desa o Compartir per guardar la imatge."
            }));
        }
        if (api !== 'generate') return Promise.resolve(jsonResp({ ok: false, error: 'Unknown API' }));

        var imageData = fdParam(fd, 'image') || '';
        var desc = (fdParam(fd, 'desc') || '').trim();
        var style = (fdParam(fd, 'style') || 'illustration').trim();

        if (!imageData) return Promise.resolve(jsonResp({ ok: false, error: 'No image data' }));

        var base64 = imageData.replace(/^data:image\/[a-zA-Z]+;base64,/, '');
        var basePrompt = PAINT_STYLE_PROMPTS[style] || PAINT_STYLE_PROMPTS['illustration'];
        var promptText = basePrompt
            + "Do NOT keep any of the original sketch lines, strokes, or hand-drawn artifacts in the output. "
            + "Create the image from scratch depicting the same subject and composition as the sketch.";
        if (desc) promptText += ' The user describes the image as: "' + desc + '".';
        promptText += " Output only the final clean image with no sketch lines visible.";

        var userParts = [
            { text: promptText },
            { image: base64, mime: 'image/png' }
        ];

        // 1) OpenAI-compatible endpoint
        var cfg = getConfig();
        var lastError = '';
        var engineUsed = 'openai';

        var firstTry;
        if (cfg.openaiUrl) {
            firstTry = aiComplete({
                engine: 'openai',
                userParts: userParts,
                temperature: 1,
                maxTokens: 4096
            });
        } else {
            firstTry = Promise.resolve({ ok: false, error: 'OpenAI endpoint not configured' });
        }

        return firstTry.then(function (ai) {
            var genImage = '', genMime = 'image/png', genText = '', usage = { input: 0, output: 0 };
            if (ai.ok && ai.text) {
                genText = ai.text;
                usage = ai.usage;
                var m = ai.text.match(/data:image\/([a-zA-Z+]+);base64,([A-Za-z0-9+\/=]+)/);
                if (m) {
                    genImage = m[2];
                    genMime = 'image/' + m[1];
                } else if (/!\[[^\]]*\]\(([^)]+)\)/.test(ai.text)) {
                    lastError = 'Image URL in text (unsupported)';
                } else {
                    lastError = 'OpenAI endpoint did not return an image';
                }
            } else {
                lastError = ai.error || 'OpenAI endpoint failed';
            }

            if (genImage) {
                return jsonResp({ ok: true, usage: usage, text: genText, engine: engineUsed, image: 'data:' + genMime + ';base64,' + genImage });
            }

            // 2) Fallback: Gemini image generation
            if (!cfg.geminiKey) {
                return jsonResp({ ok: false, error: 'OpenAI: ' + lastError + ' | Gemini: ' + noConfigError() });
            }
            engineUsed = 'gemini';
            return aiComplete({
                engine: 'gemini',
                userParts: userParts,
                temperature: 1,
                imageOutput: true,
                geminiModel: 'gemini-2.5-flash-image',
                maxTokens: 8192
            }).then(function (geminiRes) {
                if (!geminiRes.ok) {
                    return jsonResp({ ok: false, error: 'OpenAI: ' + lastError + ' | Gemini: ' + geminiRes.error });
                }
                if (!geminiRes.images || !geminiRes.images.length) {
                    return jsonResp({ ok: false, error: 'OpenAI: ' + lastError + ' | Gemini no ha retornat cap imatge' });
                }
                var img = geminiRes.images[0];
                return jsonResp({
                    ok: true,
                    usage: geminiRes.usage,
                    text: geminiRes.text,
                    engine: engineUsed,
                    image: 'data:' + img.mimeType + ';base64,' + img.data
                });
            });
        });
    }

    // ═══════════════════════════════════════════════════════════════════════
    // Config dialog (🤖 button injected into each AI plugin header)
    // ═══════════════════════════════════════════════════════════════════════

    function showConfigDialog(onSaved) {
        var cfg = getConfig();

        var overlay = document.createElement('div');
        overlay.style.cssText = 'position:fixed;inset:0;background:rgba(0,0,0,.7);z-index:9999;display:flex;align-items:center;justify-content:center;padding:16px';

        var panel = document.createElement('div');
        panel.style.cssText = 'background:#141428;border:1px solid #2a2a4a;border-radius:14px;padding:20px;max-width:420px;width:100%;max-height:90vh;overflow-y:auto;color:#E0E0E0;font-family:inherit';

        var title = document.createElement('div');
        title.textContent = '🤖 Configuració del motor d\'IA';
        title.style.cssText = 'font-size:1.05rem;font-weight:700;color:#90CAF9;margin-bottom:14px';
        panel.appendChild(title);

        function field(labelText, inputType, value, placeholder) {
            var wrap = document.createElement('div');
            wrap.style.marginBottom = '10px';
            var lab = document.createElement('div');
            lab.textContent = labelText;
            lab.style.cssText = 'font-size:.75rem;color:#78909C;margin-bottom:4px';
            wrap.appendChild(lab);
            var inp = document.createElement('input');
            inp.type = inputType;
            inp.value = value || '';
            inp.placeholder = placeholder || '';
            inp.style.cssText = 'width:100%;padding:10px;border-radius:8px;border:1px solid #333;background:#0d0d1e;color:#E0E0E0;font-size:.9rem;box-sizing:border-box';
            wrap.appendChild(inp);
            panel.appendChild(wrap);
            return inp;
        }

        var engineSel = document.createElement('select');
        engineSel.style.cssText = 'width:100%;padding:10px;border-radius:8px;border:1px solid #333;background:#0d0d1e;color:#E0E0E0;font-size:.9rem;margin-bottom:10px';
        engineSel.innerHTML = '<option value="openai">OpenAI-compatible (endpoint propi)</option><option value="gemini">Google Gemini (clau d\'API)</option>';
        // Default Gemini model: gemini-3.8-flash (2.0/2.5 are deprecated by Google)
        engineSel.value = cfg.engine || 'openai';
        var engWrap = document.createElement('div');
        engWrap.style.marginBottom = '4px';
        var engLab = document.createElement('div');
        engLab.textContent = 'Motor';
        engLab.style.cssText = 'font-size:.75rem;color:#78909C;margin-bottom:4px';
        engWrap.appendChild(engLab);
        engWrap.appendChild(engineSel);
        panel.appendChild(engWrap);

        var urlInp = field('URL de l\'endpoint OpenAI-compatible', 'text', cfg.openaiUrl, 'https://el-meu-servidor/v1');
        var keyInp = field('Clau de l\'endpoint (o clau Gemini)', 'password', cfg.engine === 'gemini' ? cfg.geminiKey : cfg.openaiKey, cfg.engine === 'gemini' ? 'AIza...' : 'sk-...');
        var modelInp = field('Model', 'text', cfg.engine === 'gemini' ? (cfg.geminiModel || 'gemini-3.8-flash') : (cfg.openaiModel || 'gpt-4o-mini'), 'gpt-4o-mini / gemini-3.8-flash');

        function syncLabels() {
            if (engineSel.value === 'gemini') {
                urlInp.parentNode.style.display = 'none';
                keyInp.previousSibling.textContent = 'Clau de Google Gemini';
                keyInp.placeholder = 'AIza...';
                modelInp.value = cfg.geminiModel || 'gemini-3.8-flash';
                modelInp.placeholder = 'gemini-3.8-flash';
            } else {
                urlInp.parentNode.style.display = '';
                keyInp.previousSibling.textContent = 'Clau de l\'endpoint';
                keyInp.placeholder = 'sk-...';
                modelInp.value = cfg.openaiModel || 'gpt-4o-mini';
                modelInp.placeholder = 'gpt-4o-mini';
            }
        }
        engineSel.addEventListener('change', syncLabels);
        syncLabels();

        var hint = document.createElement('div');
        hint.style.cssText = 'font-size:.7rem;color:#546E7A;margin:8px 0 14px;line-height:1.4';
        hint.textContent = 'Les dades es guarden només en aquest dispositiu (localStorage). Cap clau es comparteix amb tercers.';
        panel.appendChild(hint);

        var btnRow = document.createElement('div');
        btnRow.style.cssText = 'display:flex;gap:8px;justify-content:flex-end';
        var cancelBtn = document.createElement('button');
        cancelBtn.textContent = 'Cancel·la';
        cancelBtn.style.cssText = 'padding:10px 18px;border-radius:8px;border:1px solid #333;background:transparent;color:#78909C;cursor:pointer';
        var saveBtn = document.createElement('button');
        saveBtn.textContent = 'Desa';
        saveBtn.style.cssText = 'padding:10px 18px;border-radius:8px;border:none;background:#1565C0;color:#fff;font-weight:700;cursor:pointer';
        btnRow.appendChild(cancelBtn);
        btnRow.appendChild(saveBtn);
        panel.appendChild(btnRow);

        cancelBtn.addEventListener('click', function () { overlay.remove(); });
        saveBtn.addEventListener('click', function () {
            var next = { engine: engineSel.value };
            if (engineSel.value === 'gemini') {
                next.geminiKey = keyInp.value.trim();
                next.geminiModel = modelInp.value.trim() || 'gemini-3.8-flash';
            } else {
                next.openaiUrl = urlInp.value.trim();
                next.openaiKey = keyInp.value.trim();
                next.openaiModel = modelInp.value.trim() || 'gpt-4o-mini';
            }
            setConfig(next);
            overlay.remove();
            if (onSaved) onSaved();
        });

        overlay.appendChild(panel);
        overlay.addEventListener('click', function (e) { if (e.target === overlay) overlay.remove(); });
        document.body.appendChild(overlay);
    }

    function mountConfigButton() {
        var header = document.querySelector('.header') || document.querySelector('header');
        if (!header || header.querySelector('.ai-config-btn')) return;
        var btn = document.createElement('button');
        btn.className = 'ai-config-btn';
        btn.textContent = '🤖';
        btn.title = "Configura el motor d'IA";
        btn.style.cssText = 'background:transparent;border:1px solid #333;border-radius:10px;color:#64B5F6;font-size:1rem;padding:6px 10px;cursor:pointer;flex-shrink:0;margin-left:8px';
        btn.addEventListener('click', function () { showConfigButtonFeedback(btn); });
        header.appendChild(btn);
    }

    function showConfigButtonFeedback(btn) {
        showConfigDialog(function () {
            btn.textContent = '✓';
            setTimeout(function () { btn.textContent = '🤖'; }, 1200);
        });
    }

    if (document.readyState === 'loading') {
        document.addEventListener('DOMContentLoaded', mountConfigButton);
    } else {
        mountConfigButton();
    }

    // ═══════════════════════════════════════════════════════════════════════
    // fetch patch — route ?api= to the local handlers
    // ═══════════════════════════════════════════════════════════════════════

    var originalFetch = window.fetch.bind(window);

    window.fetch = function (input, init) {
        var url = (typeof input === 'string') ? input : (input && input.url) || '';
        var qi = url.indexOf('?api=');
        if (qi === -1) return originalFetch(input, init);

        var query = url.substring(qi + 1);
        var api = query.split('&')[0].replace('api=', '');
        var path = url.substring(0, qi);

        // Match by the exact page name (substring matching would confuse
        // 'tasks' with 'ask' — tasks.html contains the letters "ask")
        var page = (location.pathname.split('/').pop() || '').replace(/\.\w+$/, '').toLowerCase();
        if (!page) {
            var lowerPath = path.toLowerCase();
            if (lowerPath.indexOf('tasks') !== -1) page = 'tasks';
            else if (lowerPath.indexOf('quiz') !== -1) page = 'quiz';
            else if (lowerPath.indexOf('news') !== -1) page = 'news';
            else if (lowerPath.indexOf('paint') !== -1) page = 'paint';
            else if (lowerPath.indexOf('ask') !== -1) page = 'ask';
        }

        // URL query params (quiz uses GET with lang/engine/reasoning)
        var params = {};
        query.split('&').forEach(function (kv) {
            var parts = kv.split('=');
            if (parts[0]) params[decodeURIComponent(parts[0])] = decodeURIComponent(parts.slice(1).join('=') || '');
        });

        var fd = init && init.body;

        try {
            if (page === 'tasks') {
                return handleTasksApi(api, fd);
            }
            if (page === 'ask') {
                if (api === 'ask') return handleAskApi(fd);
                return Promise.resolve(jsonResp({ ok: false, error: 'Unknown API' }));
            }
            if (page === 'quiz') {
                return handleQuizApi(api, params, fd);
            }
            if (page === 'news') {
                if (api === 'news') return handleNewsApi(params);
                if (api === 'summarize') return handleNewsSummarize(fd);
                return Promise.resolve(jsonResp({ ok: false, error: 'Unknown API' }));
            }
            if (page === 'paint') {
                return handlePaintApi(api, fd);
            }
            return Promise.resolve(jsonResp({ ok: false, error: 'Unknown API' }));
        } catch (e) {
            return Promise.resolve(jsonResp({ ok: false, error: String(e) }));
        }
    };

    // Public API for plugin pages (and debugging)
    window.WebCarAI = {
        getConfig: getConfig,
        setConfig: setConfig,
        hasConfig: hasConfig,
        showConfigDialog: showConfigDialog,
        aiComplete: aiComplete
    };
})();