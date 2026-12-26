/*
 * "Vraag AI" side panel (improvement plan 3.5).
 *
 * One panel for every page. It loads the page's own prompt only when it opens, so no page gets slower. The prompt
 * stays monospace in the textarea; the answer is shown in the normal app typography, with the four kinds of
 * statements the prompt asks for as headings when the model uses them. Escape or a click outside closes the panel
 * without losing the question; every step (loading, ready, busy with elapsed time, answer, error) has its own state.
 */
(function () {
    var dialog = document.getElementById('aiPanel');
    if (!dialog) return;
    var supportsModal = typeof dialog.showModal === 'function';

    var promptText = document.getElementById('aiPromptText');
    var promptState = document.getElementById('aiPromptState');
    var promptSkeleton = document.getElementById('aiPromptSkeleton');
    var promptError = document.getElementById('aiPromptError');
    var promptActions = document.getElementById('aiPromptActions');
    var promptPage = document.getElementById('aiPanelPage');
    var copyPrompt = document.getElementById('aiCopyPrompt');
    var downloadPrompt = document.getElementById('aiDownloadPrompt');
    var copyStatus = document.getElementById('aiCopyStatus');
    var question = document.getElementById('aiQuestion');
    var ask = document.getElementById('aiAsk');
    var modelSelect = document.getElementById('aiPanelModel');
    var answer = document.getElementById('aiAnswer');
    var status = document.getElementById('aiStatus');
    var elapsed = document.getElementById('aiElapsed');
    var error = document.getElementById('aiError');
    var providerValue = document.getElementById('aiPanelProvider');
    var closeButton = document.getElementById('aiPanelClose');

    var currentKey = null;
    var lastSuggested = null;
    var loading = false;
    var loadToken = 0;
    var asking = false;
    var timer = null;
    var downloadName = 'ai-prompt.txt';

    // ---------------------------------------------------------------- open and close

    document.addEventListener('click', function (e) {
        var trigger = e.target.closest('[data-ai-open]');
        if (!trigger) return;
        e.preventDefault();
        open(trigger);
    });

    function open(trigger) {
        var page = trigger.getAttribute('data-ai-page');
        if (!page) return;
        var params = new URLSearchParams(window.location.search);
        // The training id lives in the path, not in the query string.
        (trigger.getAttribute('data-ai-params') || '').split('&').forEach(function (pair) {
            if (!pair) return;
            var i = pair.indexOf('=');
            if (i < 0) return;
            params.set(pair.slice(0, i), decodeURIComponent(pair.slice(i + 1)));
        });
        // A form on the page (the planned training) is part of this page's context, even before it is submitted.
        document.querySelectorAll('form[data-ai-context]').forEach(function (form) {
            new FormData(form).forEach(function (value, key) {
                if (typeof value === 'string' && value.trim() !== '') params.set(key, value);
            });
        });
        params.delete('page');
        // A context button (e.g. the sleep-phase analysis) can suggest a ready-made question.
        // It only replaces an empty field or an earlier suggestion, never a question the user typed.
        var suggested = trigger.getAttribute('data-ai-question') || '';
        if (question && (question.value.trim() === '' || question.value === lastSuggested)) question.value = suggested;
        lastSuggested = suggested;

        var key = page + '?' + params.toString();
        var loaded = promptText && promptText.value;
        if (key !== currentKey) {
            currentKey = key;
            resetAnswer();
            loadPrompt(page, params);
        } else if (!loaded) {
            // Same page, but the prompt failed or never finished: try again instead of showing an empty panel.
            resetAnswer();
            loadPrompt(page, params);
        }

        if (supportsModal) {
            if (!dialog.open) dialog.showModal();
        } else {
            dialog.setAttribute('open', '');
        }
        document.body.classList.add('ai-open');
        if (closeButton) closeButton.focus();
    }

    function close() {
        if (supportsModal && dialog.open) dialog.close();
        else dialog.removeAttribute('open');
        document.body.classList.remove('ai-open');
        if (timer) {
            clearInterval(timer);
            timer = null;
        }
    }

    if (closeButton) closeButton.addEventListener('click', close);
    dialog.addEventListener('click', function (e) {
        // The dialog itself is the transparent backdrop; the panel is the inner element.
        if (e.target === dialog) close();
    });
    dialog.addEventListener('cancel', function () {
        document.body.classList.remove('ai-open');
        if (timer) {
            clearInterval(timer);
            timer = null;
        }
    });

    // ---------------------------------------------------------------- prompt

    function loadPrompt(page, params) {
        loading = true;
        var token = ++loadToken;
        if (promptSkeleton) promptSkeleton.hidden = false;
        if (promptText) promptText.hidden = true;
        if (promptActions) promptActions.hidden = true;
        if (promptError) promptError.hidden = true;
        if (promptPage) promptPage.hidden = true;
        setPromptState('laden…');
        setBusy(true);

        var query = new URLSearchParams(params);
        query.set('page', page);
        fetch('/ai/prompt?' + query.toString(), { headers: { Accept: 'application/json' } })
            .then(function (response) {
                return response.json().catch(function () { return null; }).then(function (data) {
                    return { ok: response.ok, status: response.status, data: data };
                });
            })
            .then(function (result) {
                if (token !== loadToken) return;
                if (!result.ok || !result.data || !result.data.prompt) {
                    fail((result.data && result.data.error) || 'De prompt voor deze pagina kon niet geladen worden.');
                    return;
                }
                if (promptSkeleton) promptSkeleton.hidden = true;
                if (promptText) {
                    promptText.value = result.data.prompt;
                    promptText.hidden = false;
                    promptText.scrollTop = 0;
                }
                if (promptActions) promptActions.hidden = false;
                if (promptPage) {
                    promptPage.textContent = result.data.title || '';
                    promptPage.hidden = !result.data.title;
                }
                downloadName = result.data.downloadName || 'ai-prompt.txt';
                setPromptState('prompt klaar');
                setBusy(false);
            })
            .catch(function () {
                if (token !== loadToken) return;
                fail('Geen verbinding met de app. Probeer het opnieuw.');
            });

        function fail(text) {
            if (promptSkeleton) promptSkeleton.hidden = true;
            if (promptText) promptText.hidden = true;
            if (promptActions) promptActions.hidden = true;
            if (promptError) {
                promptError.textContent = text;
                promptError.hidden = false;
            }
            setPromptState('niet geladen');
            setBusy(false);
        }
    }

    function setPromptState(text) {
        if (promptState) promptState.textContent = text;
    }

    function setBusy(busy) {
        loading = busy;
        if (ask) ask.disabled = busy || !promptText || !promptText.value;
    }

    /**
     * The text that is copied, downloaded and sent: the page's prompt plus the question the user typed, in one
     * block between <vraag> tags. Copying is the main route (a free model is often busy), so the question must
     * travel with it.
     */
    function promptWithQuestion() {
        var text = promptText ? promptText.value : '';
        var typed = question ? question.value.trim() : '';
        if (typed) text += '\n\n<vraag>\n' + typed + '\n</vraag>';
        return text;
    }

    if (copyPrompt) copyPrompt.addEventListener('click', function () {
        var text = promptWithQuestion();
        if (!text) return;
        copy(text, promptText).then(function () {
            var original = copyPrompt.textContent;
            copyPrompt.textContent = 'Gekopieerd ✓';
            if (copyStatus) copyStatus.textContent = 'Prompt gekopieerd naar het klembord.';
            window.setTimeout(function () {
                copyPrompt.textContent = original;
                if (copyStatus) copyStatus.textContent = '';
            }, 2000);
        });
    });

    if (downloadPrompt) downloadPrompt.addEventListener('click', function () {
        var text = promptWithQuestion();
        if (!text) return;
        var blob = new Blob([text], { type: 'text/plain;charset=utf-8' });
        var url = URL.createObjectURL(blob);
        var link = document.createElement('a');
        link.href = url;
        link.download = downloadName;
        document.body.appendChild(link);
        link.click();
        link.remove();
        window.setTimeout(function () { URL.revokeObjectURL(url); }, 1000);
    });

    function copy(text, fallback) {
        if (navigator.clipboard && navigator.clipboard.writeText) {
            return navigator.clipboard.writeText(text).catch(function () { return legacyCopy(fallback); });
        }
        return Promise.resolve(legacyCopy(fallback));
    }

    function legacyCopy(element) {
        if (!element) return;
        element.hidden = false;
        element.select();
        try { document.execCommand('copy'); } catch (e) { /* nothing better available */ }
        if (element.setSelectionRange) element.setSelectionRange(0, 0);
        element.blur();
    }

    // ---------------------------------------------------------------- ask

    // Remember the model the user picked, so every page and a reload keep it (same key as the /ai page).
    var MODEL_KEY = 'rc.aiModel';
    if (modelSelect) {
        try {
            var saved = localStorage.getItem(MODEL_KEY);
            if (saved && Array.prototype.some.call(modelSelect.options, function (o) { return o.value === saved; })) {
                modelSelect.value = saved;
            }
        } catch (e) { /* private mode: no storage, no problem */ }
        modelSelect.addEventListener('change', function () {
            try { localStorage.setItem(MODEL_KEY, modelSelect.value); } catch (e) { /* ignore */ }
        });
    }

    if (ask) ask.addEventListener('click', function () {
        if (asking || loading || !promptText || !promptText.value) return;
        asking = true;
        ask.disabled = true;
        ask.setAttribute('aria-busy', 'true');
        if (error) {
            error.hidden = true;
            error.textContent = '';
        }
        resetAnswer();
        if (status) status.hidden = false;
        var started = Date.now();
        if (elapsed) elapsed.textContent = '0 s';
        timer = window.setInterval(function () {
            if (elapsed) elapsed.textContent = Math.floor((Date.now() - started) / 1000) + ' s';
        }, 1000);

        var text = promptWithQuestion();

        fetch('/ai/answer', {
            method: 'POST',
            headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
            body: new URLSearchParams({ prompt: text, model: modelSelect ? modelSelect.value : '' })
        }).then(function (response) {
            return response.json().catch(function () { return null; }).then(function (data) {
                return { ok: response.ok, status: response.status, data: data };
            });
        }).then(function (result) {
            if (!result.ok) {
                var message = (result.data && result.data.error) || 'De AI-aanvraag is mislukt. Probeer het opnieuw.';
                if (result.status === 429 && message.toLowerCase().indexOf('model') < 0) {
                    message += ' Kies een ander gratis model of probeer het later opnieuw.';
                }
                showError(message);
                return;
            }
            if (!result.data || !result.data.answer) {
                showError('Het model gaf een leeg antwoord. Probeer het opnieuw.');
                return;
            }
            if (providerValue && result.data.provider) providerValue.textContent = result.data.provider;
            renderAnswer(result.data.answer);
        }).catch(function () {
            showError('Geen verbinding met de app. Probeer het opnieuw.');
        }).then(function () {
            stopBusy();
        });
    });

    function stopBusy() {
        if (timer) {
            clearInterval(timer);
            timer = null;
        }
        if (status) status.hidden = true;
        asking = false;
        if (ask) {
            ask.disabled = false;
            ask.removeAttribute('aria-busy');
        }
    }

    function showError(text) {
        if (!error) return;
        error.textContent = text;
        error.hidden = false;
    }

    function resetAnswer() {
        if (answer) {
            answer.textContent = '';
            answer.hidden = true;
        }
        if (error) {
            error.textContent = '';
            error.hidden = true;
        }
        if (status) status.hidden = true;
    }

    // ---------------------------------------------------------------- answer: the four kinds

    var KINDS = [
        ['gemeten feiten', 'Gemeten feiten'],
        ['statistische verbanden', 'Statistische verbanden'],
        ['mogelijke verklaringen', 'Mogelijke verklaringen'],
        ['speculatie', 'Speculatie']
    ];

    function heading(line) {
        var text = line.trim()
            .replace(/^#+\s*/, '')
            .replace(/^\d+[.)]\s*/, '')
            .replace(/^[-*>•\s]+/, '')
            .replace(/[*_`]/g, '')
            .replace(/[:.\s]+$/, '')
            .toLowerCase();
        for (var i = 0; i < KINDS.length; i++) {
            if (text === KINDS[i][0]) return KINDS[i][1];
        }
        return null;
    }

    function renderAnswer(text) {
        if (!answer) return;
        answer.textContent = '';
        var section = null;
        var list = null;
        var paragraph = null;

        function newSection(title) {
            var box = document.createElement('section');
            box.className = 'ai-kind';
            if (title) {
                var h = document.createElement('h4');
                h.textContent = title;
                box.appendChild(h);
            }
            answer.appendChild(box);
            list = null;
            paragraph = null;
            return box;
        }

        function addLine(box, line) {
            var trimmed = line.trim();
            if (!trimmed) {
                paragraph = null;
                list = null;
                return;
            }
            var bullet = /^([-*•]|\d+[.)])\s+/.test(trimmed);
            if (bullet) {
                if (!list) {
                    list = document.createElement('ul');
                    box.appendChild(list);
                }
                var item = document.createElement('li');
                item.textContent = trimmed.replace(/^([-*•]|\d+[.)])\s+/, '');
                list.appendChild(item);
                paragraph = null;
                return;
            }
            if (!paragraph) {
                paragraph = document.createElement('p');
                box.appendChild(paragraph);
            } else {
                paragraph.appendChild(document.createTextNode(' '));
            }
            paragraph.appendChild(document.createTextNode(trimmed.replace(/\*\*/g, '')));
            list = null;
        }

        text.replace(/\r\n?/g, '\n').split('\n').forEach(function (line) {
            var kind = heading(line);
            if (kind) {
                section = newSection(kind);
                return;
            }
            if (!section) section = newSection(null);
            addLine(section, line);
        });

        answer.hidden = false;
    }
})();
