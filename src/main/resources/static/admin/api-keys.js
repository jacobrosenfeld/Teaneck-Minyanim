/* API keys page: create modal behaviour and the one-time key copy button. */
(function () {
    'use strict';

    function ready(fn) {
        if (document.readyState !== 'loading') fn();
        else document.addEventListener('DOMContentLoaded', fn);
    }

    function toast(message, type) {
        if (typeof window.showToast === 'function') window.showToast(message, type);
    }

    ready(function () {
        var page = document.getElementById('api-keys-page');
        var owner = document.getElementById('key-owner');
        var shulList = document.getElementById('shul-list');
        var shulFilter = document.getElementById('shul-filter');
        var shulCount = document.getElementById('shul-count');
        var shulEmpty = document.getElementById('shul-empty');
        var scopeList = document.getElementById('scope-list');
        var radios = document.querySelectorAll('input[name="permissions"]');

        function shulItems() {
            return shulList ? Array.prototype.slice.call(shulList.querySelectorAll('.shul-item')) : [];
        }

        // Only the owner's accessible shuls can be chosen; super admins can use every shul.
        function accessible(item) { return item.getAttribute('data-accessible') !== 'false'; }

        function updateShulCount() {
            if (!shulCount) return;
            var items = shulItems().filter(accessible);
            var checked = items.filter(function (i) { return i.querySelector('input').checked; }).length;
            shulCount.textContent = checked + ' of ' + items.length + ' selected';
        }

        function applyShulVisibility() {
            var term = shulFilter ? shulFilter.value.trim().toLowerCase() : '';
            var shown = 0;
            shulItems().forEach(function (item) {
                var match = accessible(item) && (!term || item.getAttribute('data-name').indexOf(term) !== -1);
                item.hidden = !match;
                if (match) shown++;
            });
            if (shulEmpty) shulEmpty.hidden = shown > 0;
            updateShulCount();
        }

        function filterShuls() {
            if (!owner || !shulList) return;
            var option = owner.options[owner.selectedIndex];
            var isSuper = !!option && option.getAttribute('data-super') === 'true';
            var allowed = option && option.value
                ? (option.getAttribute('data-shuls') || '').split(',').filter(Boolean) : [];
            shulItems().forEach(function (item) {
                var input = item.querySelector('input');
                var ok = isSuper || allowed.indexOf(input.value) !== -1;
                item.setAttribute('data-accessible', ok ? 'true' : 'false');
                input.disabled = !ok;
                if (!ok) input.checked = false;
            });
            applyShulVisibility();
        }

        function setVisibleShuls(checked) {
            shulItems().forEach(function (item) {
                if (!item.hidden && accessible(item)) item.querySelector('input').checked = checked;
            });
            updateShulCount();
        }

        if (shulFilter) shulFilter.addEventListener('input', applyShulVisibility);
        if (shulList) shulList.addEventListener('change', updateShulCount);
        var selectAll = document.getElementById('shul-select-all');
        var clearAll = document.getElementById('shul-clear');
        if (selectAll) selectAll.addEventListener('click', function () { setVisibleShuls(true); });
        if (clearAll) clearAll.addEventListener('click', function () { setVisibleShuls(false); });

        function syncScopes() {
            if (!scopeList) return;
            var specific = document.getElementById('perm-scopes');
            var on = !!specific && specific.checked;
            scopeList.hidden = !on;
            Array.prototype.forEach.call(scopeList.querySelectorAll('input[type="checkbox"]'), function (c) {
                c.disabled = !on;
            });
        }

        if (owner) owner.addEventListener('change', filterShuls);
        Array.prototype.forEach.call(radios, function (r) { r.addEventListener('change', syncScopes); });
        filterShuls();
        syncScopes();

        // After a create POST the address is /admin/api-keys/create; make a reload GET the page instead of
        // re-submitting the form.
        if (window.history && window.history.replaceState && /\/api-keys\/create\/?$/.test(window.location.pathname)) {
            window.history.replaceState(null, '', '/admin/api-keys');
        }

        // Reopen the create modal when the server re-rendered it with a validation error.
        if (page && page.getAttribute('data-open-create') === 'true' && window.jQuery) {
            window.jQuery('#create-key-modal').modal('show');
        }

        // One-time key panel: copy button.
        var copyBtn = document.getElementById('copy-key-btn');
        if (copyBtn) {
            copyBtn.addEventListener('click', function () {
                var valueEl = document.getElementById('new-key-value');
                var label = document.getElementById('copy-key-label');
                var feedback = document.getElementById('copy-key-feedback');
                var text = valueEl ? valueEl.textContent.trim() : '';

                function done(ok) {
                    var message = ok ? 'Copied to clipboard.' : 'Could not copy automatically. Select the key and copy it manually.';
                    if (feedback) feedback.textContent = message;
                    if (label && ok) {
                        label.textContent = 'Copied';
                        setTimeout(function () { label.textContent = 'Copy key'; }, 2000);
                    }
                    toast(message, ok ? 'success' : 'error');
                }

                if (navigator.clipboard && navigator.clipboard.writeText) {
                    navigator.clipboard.writeText(text).then(function () { done(true); }, function () { done(false); });
                } else {
                    done(false);
                }
            });
        }
    });
})();
