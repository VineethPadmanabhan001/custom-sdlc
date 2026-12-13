/*
 * The shell's script (slice 1c, section 9.1; WP33). Plain ES2017: no modules, no library, no build step.
 * Text goes into the page through textContent only (section 1). Every form works without this file.
 *
 *   aisdlc.stream(url, handlers)  An EventSource. handlers maps an event name to function (data, event), where data is
 *                                 the event's JSON, parsed. EventSource reconnects by itself and sends Last-Event-ID.
 *   aisdlc.setText(element, text) Puts text into an element.
 *   <button type="button" data-copy="#some-id">Copy</button>
 *                                 Copies the text of #some-id (or its value, for a field) with navigator.clipboard.
 *   <form data-confirm="Question?"> Asks first. When the developer agrees, a field name="confirm" in the form is set to
 *                                 "yes", so the server can tell a confirmed post from one sent without this script.
 *   The approval banner and the "(!)" title prefix follow /notifications/stream (section 9.11).
 *   A screen marked data-refresh-on-run reloads when the run of its feature changes state. When a field on the page
 *   has been changed, a notice offers the reload instead, so nothing typed is lost. Screens may also listen for the
 *   document event "aisdlc:run", whose detail is {repo, feature, status}.
 */
(function () {
  'use strict';

  var aisdlc = window.aisdlc = window.aisdlc || {};
  var TITLE_MARK = '(!) ';
  var REPO_ID = /^[0-9a-f]{12}$/;
  var FEATURE = /^[a-z][a-z0-9-]{1,39}$/;
  var edited = false;
  var reloadTimer = null;

  aisdlc.setText = function (element, text) {
    if (element) {
      element.textContent = text === null || text === undefined ? '' : String(text);
    }
  };

  aisdlc.stream = function (url, handlers) {
    var source = new EventSource(url);
    Object.keys(handlers || {}).forEach(function (name) {
      source.addEventListener(name, function (event) {
        var data;
        try {
          data = JSON.parse(event.data);
        } catch (e) {
          return;
        }
        handlers[name](data, event);
      });
    });
    return source;
  };

  function findTarget(selector) {
    try {
      return document.querySelector(selector);
    } catch (e) {
      return null;
    }
  }

  function flash(button, text) {
    var label = button.getAttribute('data-label') || button.textContent;
    button.setAttribute('data-label', label);
    aisdlc.setText(button, text);
    window.setTimeout(function () {
      aisdlc.setText(button, label);
    }, 1500);
  }

  function copyButtons() {
    document.addEventListener('click', function (event) {
      var button = event.target && event.target.closest ? event.target.closest('[data-copy]') : null;
      if (!button) {
        return;
      }
      var target = findTarget(button.getAttribute('data-copy'));
      if (!target || !navigator.clipboard) {
        flash(button, 'Copy failed');
        return;
      }
      var text = 'value' in target && (target.tagName === 'TEXTAREA' || target.tagName === 'INPUT')
        ? target.value : target.textContent;
      navigator.clipboard.writeText(text).then(function () {
        flash(button, 'Copied');
      }, function () {
        flash(button, 'Copy failed');
      });
    });
  }

  function confirmForms() {
    document.addEventListener('submit', function (event) {
      var form = event.target;
      var question = form && form.getAttribute ? form.getAttribute('data-confirm') : null;
      if (!question) {
        return;
      }
      if (!window.confirm(question)) {
        event.preventDefault();
        return;
      }
      var field = form.querySelector('input[name="confirm"]');
      if (field) {
        field.value = 'yes';
      }
    });
  }

  function watchEdits() {
    document.addEventListener('input', function () {
      edited = true;
    });
    document.addEventListener('change', function () {
      edited = true;
    });
  }

  function showApprovals(data) {
    var waiting = data && typeof data.waiting === 'number' ? data.waiting : 0;
    var banner = document.getElementById('approval-banner');
    var link = document.getElementById('approval-link');
    if (banner) {
      banner.hidden = waiting === 0;
    }
    if (link) {
      var href = '/';
      if (waiting > 0 && REPO_ID.test(String(data.repo)) && FEATURE.test(String(data.feature))) {
        href = '/r/' + encodeURIComponent(data.repo) + '/f/' + encodeURIComponent(data.feature) + '/live';
      }
      link.setAttribute('href', href);
    }
    var marked = document.title.indexOf(TITLE_MARK) === 0;
    if (waiting > 0 && !marked) {
      document.title = TITLE_MARK + document.title;
    } else if (waiting === 0 && marked) {
      document.title = document.title.substring(TITLE_MARK.length);
    }
  }

  function runChanged(data) {
    if (!data) {
      return;
    }
    document.dispatchEvent(new CustomEvent('aisdlc:run', { detail: data }));
    var screen = document.querySelector('[data-refresh-on-run]');
    var body = document.body;
    if (!screen || data.repo !== body.getAttribute('data-repo') || data.feature !== body.getAttribute('data-feature')) {
      return;
    }
    if (edited) {
      var notice = document.getElementById('run-changed');
      if (notice) {
        notice.hidden = false;
      }
      return;
    }
    if (reloadTimer === null) {
      // several changes in a row give one reload
      reloadTimer = window.setTimeout(function () {
        window.location.reload();
      }, 400);
    }
  }

  function init() {
    copyButtons();
    confirmForms();
    watchEdits();
    if (document.querySelector('[data-ui-stopped]') || !window.EventSource) {
      return;
    }
    aisdlc.stream('/notifications/stream', { approvals: showApprovals, run: runChanged });
  }

  if (document.readyState === 'loading') {
    document.addEventListener('DOMContentLoaded', init);
  } else {
    init();
  }
}());
