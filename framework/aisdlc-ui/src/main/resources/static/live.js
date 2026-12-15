/*
 * The live run panel's script (slice 1c, section 9.5; WP34). Plain ES2017: no modules, no library, no build step.
 * Text goes into the page through textContent only (section 1); elements are made with createElement.
 * Every page works without this file: it shows a snapshot with Refresh.
 *
 *   #live            the run panel, or "Agent activity" on the current stage's page (UI redesign, step 3), which shows
 *                    the last data-max-items steps and opens the stream only while an agent works: follows data-stream (events answer, item, agents, permission, build, usage) and keeps
 *                    the run line, the waiting approvals (with their three buttons), the agents, the items and the
 *                    build lines up to date.
 *   main#live-agent  one agent: follows its stream (item, output, agents, usage); a shell command's output lines go
 *                    under the tool call that started them.
 *   main#terminal    a terminal session: follows its stream (item, agents).
 *
 * Items carry their sequence number as the SSE id; the browser sends Last-Event-ID when it reconnects, and items already
 * shown (data-last-seq) are not added twice.
 */
(function () {
  'use strict';

  var MAX_ITEMS = 1000;
  var MAX_BUILDS = 1000;

  function el(tag, cls, text) {
    var e = document.createElement(tag);
    if (cls) {
      e.className = cls;
    }
    if (text !== undefined && text !== null) {
      e.textContent = String(text);
    }
    return e;
  }

  function word(s) {
    return String(s === null || s === undefined ? '' : s).toLowerCase().replace(/[^a-z0-9.-]/g, '-');
  }

  function shortName(agent) {
    if (!agent) {
      return '';
    }
    var i = String(agent).lastIndexOf(':');
    return i >= 0 ? String(agent).substring(i + 1) : String(agent);
  }

  // a duration as the server writes it (Times.took): 1 min 40 s
  function took(ms) {
    if (typeof ms !== 'number' || ms < 0) {
      return '';
    }
    var s = Math.floor(ms / 1000);
    var min = Math.floor(s / 60);
    var h = Math.floor(min / 60);
    if (h >= 24) {
      return Math.floor(h / 24) + (h < 48 ? ' day ' : ' days ') + (h % 24) + ' h';
    }
    return h > 0 ? h + ' h ' + (min % 60) + ' min' : min > 0 ? min + ' min ' + (s % 60) + ' s' : s + ' s';
  }

  // a step's time as the server writes it (Times.seconds): 09:12:04, on this machine's clock
  function clock(iso) {
    var d = new Date(iso);
    if (!iso || isNaN(d.getTime())) {
      return iso;
    }
    function two(n) {
      return (n < 10 ? '0' : '') + n;
    }
    return two(d.getHours()) + ':' + two(d.getMinutes()) + ':' + two(d.getSeconds());
  }

  function setText(id, text) {
    var e = document.getElementById(id);
    if (e) {
      e.textContent = text === null || text === undefined ? '' : String(text);
    }
  }

  function trim(list, max) {
    while (list && list.children.length > max) {
      list.removeChild(list.firstElementChild);
    }
  }

  function lastSeqOf(main) {
    var n = parseInt(main.getAttribute('data-last-seq') || '0', 10);
    return isNaN(n) ? 0 : n;
  }

  function stream(url, handlers) {
    if (!window.EventSource || !window.aisdlc || !window.aisdlc.stream || !url) {
      return null;
    }
    return window.aisdlc.stream(url, handlers);
  }

  // ---- items ----

  function itemRow(i) {
    var li = el('li', 'item kind-' + word(i.kind));
    li.setAttribute('data-seq', String(i.seq));
    li.appendChild(el('span', 'time', clock(i.time)));
    li.appendChild(document.createTextNode(' '));
    li.appendChild(el('span', 'agent', i.label));
    li.appendChild(document.createTextNode(' '));
    li.appendChild(el('span', 'tool', i.tool));
    li.appendChild(document.createTextNode(' '));
    li.appendChild(el('span', 'summary', i.summary !== null && i.summary !== undefined ? i.summary
      : (i.detail !== null && i.detail !== undefined ? i.detail : '')));
    return li;
  }

  function agentRows(body, agents, linkBase) {
    if (!body) {
      return;
    }
    while (body.firstChild) {
      body.removeChild(body.firstChild);
    }
    (agents || []).forEach(function (a) {
      var tr = el('tr');
      tr.setAttribute('data-key', String(a.key));
      var name = el('td');
      if (linkBase) {
        var link = el('a', null, a.label);
        link.setAttribute('href', linkBase + encodeURIComponent(String(a.key)));
        name.appendChild(link);
      } else {
        name.textContent = String(a.label === null || a.label === undefined ? '' : a.label);
      }
      tr.appendChild(name);
      tr.appendChild(el('td', null, a.model));
      tr.appendChild(el('td', null, a.state));
      tr.appendChild(el('td', null, a.toolCalls));
      tr.appendChild(el('td', null, took(a.tookMs)));
      body.appendChild(tr);
    });
    var table = document.getElementById('agents-table');
    var none = document.getElementById('no-agents');
    var empty = !agents || agents.length === 0;
    if (table) {
      table.hidden = empty;
    }
    if (none) {
      none.hidden = !empty;
    }
  }

  // ---- approvals ----

  function hidden(form, name, value) {
    var input = el('input');
    input.setAttribute('type', 'hidden');
    input.setAttribute('name', name);
    input.setAttribute('value', String(value));
    form.appendChild(input);
  }

  function approvalForm(p, repo, feature, decision, cls, back) {
    var form = el('form', cls);
    form.setAttribute('method', 'post');
    form.setAttribute('action', '/approvals/' + encodeURIComponent(String(p.requestId)));
    hidden(form, 'decision', decision);
    hidden(form, 'repo', repo);
    hidden(form, 'feature', feature);
    hidden(form, 'back', back);
    return form;
  }

  // the same markup as templates/live/approval.html: change both together
  function approvalPanel(p, repo, feature, back) {
    var box = el('div', 'approval panel');
    box.setAttribute('data-request', String(p.requestId));
    var what = el('p', 'what');
    what.appendChild(el('span', 'badge warn', p.kind));
    what.appendChild(document.createTextNode(' '));
    what.appendChild(el('code', 'target', p.command || p.path || p.url || p.toolName || ''));
    box.appendChild(what);
    if (p.intention) {
      box.appendChild(el('div', 'label-line', 'Why the agent wants it'));
      box.appendChild(el('p', 'muted intention', p.intention));
    }
    box.appendChild(el('div', 'label-line', 'Why you are asked'));
    box.appendChild(el('p', 'muted', 'Nothing you allowed in this run covers this request. Your choice is recorded in the audit trail.'));
    var actions = el('div', 'actions');
    var once = approvalForm(p, repo, feature, 'once', 'approve-once', back);
    once.appendChild(el('button', 'primary', 'Allow once'));
    actions.appendChild(once);
    (p.scopes || []).forEach(function (s) {
      var run = approvalForm(p, repo, feature, 'run', 'approve-run', back);
      hidden(run, 'scope', s.key);
      run.appendChild(el('button', null, 'Allow for this run: ' + s.label));
      actions.appendChild(run);
    });
    var deny = approvalForm(p, repo, feature, 'deny', 'deny', back);
    var reason = el('input');
    reason.setAttribute('type', 'text');
    reason.setAttribute('name', 'reason');
    reason.setAttribute('maxlength', '500');
    reason.setAttribute('placeholder', 'Reason the agent will see (optional)');
    reason.setAttribute('aria-label', 'Reason the agent will see');
    deny.appendChild(reason);
    deny.appendChild(el('button', 'danger', 'Deny'));
    actions.appendChild(deny);
    box.appendChild(actions);
    return box;
  }

  function findByAttr(root, selector, attr, value) {
    var all = root.querySelectorAll(selector);
    for (var i = 0; i < all.length; i++) {
      if (all[i].getAttribute(attr) === String(value)) {
        return all[i];
      }
    }
    return null;
  }

  // ---- the run panel ----

  function runPanel(main) {
    var repo = main.getAttribute('data-repo-id');
    var feature = main.getAttribute('data-feature-name');
    var agentBase = main.getAttribute('data-agent-base');
    var allBuilds = main.getAttribute('data-all-builds') === 'yes';
    var back = main.getAttribute('data-back') === 'stage' ? 'stage' : 'live';
    var maxItems = parseInt(main.getAttribute('data-max-items') || '', 10) || MAX_ITEMS;
    var lastSeq = lastSeqOf(main);
    var items = document.getElementById('items');
    var builds = document.getElementById('builds');
    var approvals = document.getElementById('approvals');
    var lastBuild = 0;
    if (builds) {
      Array.prototype.forEach.call(builds.children, function (li) {
        var n = parseInt(li.getAttribute('data-seq') || '0', 10);
        if (n > lastBuild) {
          lastBuild = n;
        }
      });
    }

    function noneWaiting() {
      var none = document.getElementById('no-approvals');
      if (none && approvals) {
        none.hidden = approvals.querySelectorAll('.approval').length > 0;
      }
    }

    stream(main.getAttribute('data-stream'), {
      answer: function (v) {
        var words = document.getElementById('run-words');
        var said = words ? findByAttr(words, 'li', 'data-status', v.status) : null;
        if (said) {
          setText('run-status', said.textContent);
        }
        setText('run-agent', shortName(v.agent));
        setText('run-reason', '');
      },
      item: function (i) {
        if (!items || typeof i.seq !== 'number' || i.seq <= lastSeq) {
          return;
        }
        lastSeq = i.seq;
        items.appendChild(itemRow(i));
        trim(items, maxItems);
      },
      agents: function (list) {
        agentRows(document.getElementById('agents'), list, agentBase);
      },
      permission: function (p) {
        if (!approvals || !p || !p.requestId) {
          return;
        }
        var shown = findByAttr(approvals, '.approval', 'data-request', p.requestId);
        if (p.state === 'WAITING') {
          if (!shown) {
            approvals.appendChild(approvalPanel(p, repo, feature, back));
          }
        } else if (shown) {
          shown.parentNode.removeChild(shown);
        }
        noneWaiting();
      },
      build: function (b) {
        if (!builds || typeof b.seq !== 'number' || b.seq <= lastBuild) {
          return;
        }
        lastBuild = b.seq;
        if (!allBuilds && !b.important) {
          return;
        }
        var li = el('li', b.important ? 'important' : 'detail');
        li.setAttribute('data-seq', String(b.seq));
        li.appendChild(el('span', 'label', b.label));
        li.appendChild(document.createTextNode(' '));
        li.appendChild(el('span', 'text', b.text));
        builds.appendChild(li);
        trim(builds, MAX_BUILDS);
      },
      usage: function (u) {
        setText('run-reason', 'Last agent step: ' + shortName(u.agent) + ', ' + (u.model || '') + ', in '
          + u.inputTokens + ' and out ' + u.outputTokens + ' tokens.');
      }
    });
  }

  // ---- one agent ----

  function agentPage(main) {
    var lastSeq = lastSeqOf(main);
    var list = document.getElementById('agent-items');
    var freeTool = null;

    function outputBox(o) {
      var box = findByAttr(list, 'div.output', 'data-call', o.detail);
      if (box) {
        return box;
      }
      box = el('div', 'output mono block');
      box.setAttribute('data-call', String(o.detail));
      if (freeTool && freeTool.getAttribute('data-tool') === String(o.tool) && !freeTool.querySelector('div.output')) {
        freeTool.setAttribute('data-call', String(o.detail));
        freeTool.appendChild(box);
        freeTool = null;
      } else {
        var li = el('li', 'item output-only');
        li.setAttribute('data-call', String(o.detail));
        li.appendChild(box);
        list.appendChild(li);
      }
      return box;
    }

    stream(main.getAttribute('data-stream'), {
      item: function (i) {
        if (!list || typeof i.seq !== 'number' || i.seq <= lastSeq) {
          return;
        }
        lastSeq = i.seq;
        var li = el('li', 'item kind-' + word(i.kind));
        li.setAttribute('data-seq', String(i.seq));
        if (i.tool) {
          li.setAttribute('data-tool', String(i.tool));
        }
        li.appendChild(el('span', 'time', clock(i.time)));
        li.appendChild(document.createTextNode(' '));
        li.appendChild(el('span', 'tool', i.tool));
        li.appendChild(document.createTextNode(' '));
        li.appendChild(el('span', 'summary', i.summary !== null && i.summary !== undefined ? i.summary
          : (i.detail !== null && i.detail !== undefined ? i.detail : '')));
        list.appendChild(li);
        if (i.kind === 'tool') {
          freeTool = li;
        }
        trim(list, MAX_ITEMS);
      },
      output: function (o) {
        if (!list || typeof o.seq !== 'number' || o.seq <= lastSeq) {
          return;
        }
        lastSeq = o.seq;
        var line = el('span', 'line', o.summary);
        line.setAttribute('data-seq', String(o.seq));
        outputBox(o).appendChild(line);
      },
      agents: function (agents) {
        var a = agents && agents[0];
        var body = document.getElementById('agent-summary');
        if (!a || !body) {
          return;
        }
        setCell(body, 'model', a.model);
        setCell(body, 'state', a.state);
        setCell(body, 'tool-calls', a.toolCalls);
        setCell(body, 'took', took(a.tookMs));
        setCell(body, 'tokens', a.inputTokens + ' / ' + a.outputTokens);
      },
      usage: function (a) {
        var body = document.getElementById('agent-summary');
        if (a && body) {
          setCell(body, 'tokens', a.inputTokens + ' / ' + a.outputTokens);
        }
      }
    });
  }

  function setCell(body, cls, text) {
    var cell = body.querySelector('td.' + cls);
    if (cell) {
      cell.textContent = text === null || text === undefined ? '' : String(text);
    }
  }

  // ---- a terminal session ----

  function terminalPage(main) {
    var lastSeq = lastSeqOf(main);
    var items = document.getElementById('items');
    stream(main.getAttribute('data-stream'), {
      item: function (i) {
        if (!items || typeof i.seq !== 'number' || i.seq <= lastSeq) {
          return;
        }
        lastSeq = i.seq;
        items.appendChild(itemRow(i));
        trim(items, MAX_ITEMS);
      },
      agents: function (list) {
        agentRows(document.getElementById('agents'), list, null);
      }
    });
  }

  function init() {
    var main = document.getElementById('live');
    if (main) {
      runPanel(main);
      return;
    }
    main = document.getElementById('live-agent');
    if (main) {
      agentPage(main);
      return;
    }
    main = document.getElementById('terminal');
    if (main) {
      terminalPage(main);
    }
  }

  if (document.readyState === 'loading') {
    document.addEventListener('DOMContentLoaded', init);
  } else {
    init();
  }
}());
