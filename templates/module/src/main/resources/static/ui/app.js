(function () {
  var DICT = {
    en: {
      title: "Example Tasks",
      tasks: "Tasks",
      about: "About",
      add: "Add task",
      placeholder: "Task title",
      empty: "No tasks yet.",
      delete: "Delete",
      done: "Done",
      open: "Open",
      standalone: "Example Tasks has to be opened inside Olympus.",
      loading: "Waiting for Olympus…",
      forbidden: "You do not have permission to view tasks.",
      created: "Task created",
      deleted: "Task deleted",
      error: "Something went wrong",
      signedIn: "Signed in as",
      tenant: "Tenant",
      permissions: "EXAMPLE permissions",
      none: "None",
      module: "Example Tasks is a demo plugin. It stores tasks in its own database, isolated per tenant (the tenant you are signed into).",
      version: "Version",
      root: "Root access bypasses permission checks."
    },
    "pt-BR": {
      title: "Tarefas de exemplo",
      tasks: "Tarefas",
      about: "Sobre",
      add: "Adicionar tarefa",
      placeholder: "Título da tarefa",
      empty: "Nenhuma tarefa ainda.",
      delete: "Excluir",
      done: "Feita",
      open: "Aberta",
      standalone: "As Tarefas de exemplo precisam ser abertas dentro do Olympus.",
      loading: "Aguardando o Olympus…",
      forbidden: "Você não tem permissão para ver as tarefas.",
      created: "Tarefa criada",
      deleted: "Tarefa excluída",
      error: "Algo deu errado",
      signedIn: "Conectado como",
      tenant: "Tenant",
      permissions: "Permissões EXAMPLE",
      none: "Nenhuma",
      module: "Example Tasks é um plugin de demonstração. Ele guarda as tarefas no seu próprio banco de dados, isoladas por tenant (o tenant em que você entrou).",
      version: "Versão",
      root: "O acesso root ignora as verificações de permissão."
    }
  };

  var PERMS = ["EXAMPLE_TASK_READ", "EXAMPLE_TASK_WRITE", "EXAMPLE_TASK_DELETE"];
  var app = document.getElementById("app");
  var state = {
    embedded: window.parent !== window,
    hostOrigin: null,
    token: "",
    tenant: "",
    locale: "en",
    user: null,
    apiBase: "",
    root: false,
    perms: []
  };
  var refreshWaiters = [];
  var readyOrigin = (function () {
    try {
      if (document.referrer) return new URL(document.referrer).origin;
    } catch (e) { /* referrer was not a URL */ }
    return "*";
  })();

  function t(key) {
    var pack = DICT[state.locale] || DICT.en;
    return pack[key] || DICT.en[key] || key;
  }

  function post(message, origin) {
    if (!state.embedded) return;
    window.parent.postMessage(message, origin || state.hostOrigin || readyOrigin);
  }

  function decodeJwt(token) {
    try {
      var part = token.split(".")[1].replace(/-/g, "+").replace(/_/g, "/");
      var pad = part.length % 4 === 0 ? "" : "=".repeat(4 - (part.length % 4));
      var bytes = Uint8Array.from(atob(part + pad), function (c) { return c.charCodeAt(0); });
      return JSON.parse(new TextDecoder().decode(bytes));
    } catch (e) {
      return {};
    }
  }

  function can(permission) {
    return state.root === true || state.perms.indexOf(permission) !== -1;
  }

  function requestToken() {
    return new Promise(function (resolve) {
      refreshWaiters.push(resolve);
      post({ type: "olympus:token-request" }, state.hostOrigin || readyOrigin);
    });
  }

  function applyContext(data, origin) {
    state.hostOrigin = origin;
    state.token = data.token || "";
    state.locale = data.locale === "pt-BR" ? "pt-BR" : "en";
    state.user = data.user || null;
    state.apiBase = String(data.apiBase || "").replace(/\/$/, "");
    var claims = state.token ? decodeJwt(state.token) : {};
    state.root = claims.root === true;
    state.perms = Array.isArray(claims.perms) ? claims.perms : [];
    state.tenant = typeof claims.tenant === "string" ? claims.tenant : "";
    document.documentElement.lang = state.locale === "pt-BR" ? "pt-BR" : "en";
    document.documentElement.dataset.theme = data.colorScheme === "dark" ? "dark" : "light";
    document.title = t("title");
    var waiters = refreshWaiters.splice(0, refreshWaiters.length);
    waiters.forEach(function (fn) { fn(state.token); });
    var path = String(data.path || "").replace(/^\//, "");
    if (path === "tasks" || path === "about") {
      var next = "#/" + path;
      if (location.hash !== next) {
        location.hash = next;
        return;
      }
    }
    render();
  }

  // nosemgrep: insufficient-postmessage-origin-validation -- the sender is verified by event.source === window.parent (the Olympus shell that embeds this UI).
  window.addEventListener("message", function (event) {
    if (!state.embedded || event.source !== window.parent) return;
    var data = event.data;
    if (!data || data.type !== "olympus:context") return;
    applyContext(data, event.origin);
  });

  window.addEventListener("hashchange", function () { render(); });

  function api(method, path, body, retried) {
    var headers = { Authorization: "Bearer " + state.token, Accept: "application/json" };
    if (body) headers["Content-Type"] = "application/json";
    return fetch(state.apiBase + path, {
      method: method,
      headers: headers,
      body: body ? JSON.stringify(body) : undefined
    }).then(function (res) {
      if (res.status === 401 && !retried) {
        return requestToken().then(function () { return api(method, path, body, true); });
      }
      if (!res.ok) {
        return res.json().catch(function () { return {}; }).then(function (problem) {
          var error = new Error((problem && problem.detail) || t("error"));
          error.status = res.status;
          throw error;
        });
      }
      if (res.status === 204) return null;
      return res.json();
    });
  }

  function notify(level, message) {
    post({ type: "olympus:notify", level: level, message: message }, state.hostOrigin);
  }

  function route() {
    var hash = (location.hash || "#/tasks").replace(/^#\/?/, "");
    return hash.indexOf("about") === 0 ? "about" : "tasks";
  }

  function el(tag, className, text) {
    var node = document.createElement(tag);
    if (className) node.className = className;
    if (text != null) node.textContent = text;
    return node;
  }

  function header() {
    var bar = el("header", "top");
    var titles = el("div");
    titles.appendChild(el("h1", null, t("title")));
    var who = state.user && (state.user.name || state.user.username);
    if (who) titles.appendChild(el("p", "muted", who));
    bar.appendChild(titles);
    var nav = el("nav");
    [["tasks", t("tasks")], ["about", t("about")]].forEach(function (item) {
      var link = el("a", route() === item[0] ? "active" : "", item[1]);
      link.href = "#/" + item[0];
      nav.appendChild(link);
    });
    bar.appendChild(nav);
    return bar;
  }

  function tasksView() {
    var section = el("section", "card");
    if (!can("EXAMPLE_TASK_READ")) {
      section.appendChild(el("p", "muted", t("forbidden")));
      return section;
    }
    if (can("EXAMPLE_TASK_WRITE")) {
      var form = el("form", "row");
      var input = document.createElement("input");
      input.type = "text";
      input.maxLength = 200;
      input.required = true;
      input.placeholder = t("placeholder");
      input.setAttribute("aria-label", t("placeholder"));
      var button = el("button", null, t("add"));
      button.type = "submit";
      form.appendChild(input);
      form.appendChild(button);
      form.addEventListener("submit", function (event) {
        event.preventDefault();
        var title = input.value.trim();
        if (!title) return;
        button.disabled = true;
        api("POST", "/tasks", { title: title }).then(function () {
          input.value = "";
          notify("success", t("created"));
          return loadTasks();
        }).catch(function (err) {
          notify("error", err.message);
        }).finally(function () { button.disabled = false; });
      });
      section.appendChild(form);
    }
    section.appendChild(el("div", "list", null));
    section.lastChild.id = "task-list";
    section.lastChild.appendChild(el("p", "muted", t("loading")));
    return section;
  }

  function taskRow(task) {
    var row = el("article", "task" + (task.done ? " done" : ""));
    if (can("EXAMPLE_TASK_WRITE")) {
      var box = document.createElement("input");
      box.type = "checkbox";
      box.checked = !!task.done;
      box.setAttribute("aria-label", task.title);
      box.addEventListener("change", function () {
        api("PATCH", "/tasks/" + encodeURIComponent(task.id) + "/toggle").then(loadTasks).catch(function (err) {
          box.checked = !!task.done;
          notify("error", err.message);
        });
      });
      row.appendChild(box);
    } else {
      row.appendChild(el("span", task.done ? "pill ok" : "pill", task.done ? t("done") : t("open")));
    }
    var title = el("strong", null, task.title);
    title.appendChild(el("span", "meta", task.createdBy || ""));
    row.appendChild(title);
    if (can("EXAMPLE_TASK_DELETE")) {
      var remove = el("button", "ghost", t("delete"));
      remove.type = "button";
      remove.addEventListener("click", function () {
        remove.disabled = true;
        api("DELETE", "/tasks/" + encodeURIComponent(task.id)).then(function () {
          notify("success", t("deleted"));
          return loadTasks();
        }).catch(function (err) {
          notify("error", err.message);
          remove.disabled = false;
        });
      });
      row.appendChild(remove);
    }
    return row;
  }

  function loadTasks() {
    var list = document.getElementById("task-list");
    if (!list || !can("EXAMPLE_TASK_READ")) return Promise.resolve();
    return api("GET", "/tasks").then(function (tasks) {
      if (!document.body.contains(list)) return;
      list.textContent = "";
      if (!tasks || !tasks.length) {
        list.appendChild(el("p", "muted", t("empty")));
        return;
      }
      tasks.forEach(function (task) { list.appendChild(taskRow(task)); });
    }).catch(function (err) {
      if (!document.body.contains(list)) return;
      list.textContent = "";
      list.appendChild(el("p", "error", err.message));
    });
  }

  function aboutView() {
    var section = el("section", "card");
    section.appendChild(el("p", null, t("module")));
    var facts = document.createElement("dl");
    facts.appendChild(el("dt", null, t("version")));
    facts.appendChild(el("dd", null, "1.0.0"));
    facts.appendChild(el("dt", null, t("signedIn")));
    var person = state.user || {};
    facts.appendChild(el("dd", null, person.name || person.username || "—"));
    facts.appendChild(el("dt", null, t("tenant")));
    var tenant = state.user && state.user.tenant;
    var tenantLabel = (tenant && (tenant.key || tenant.name)) || state.tenant || "—";
    facts.appendChild(el("dd", null, tenantLabel));
    section.appendChild(facts);
    section.appendChild(el("h2", null, t("permissions")));
    var granted = state.root ? PERMS.slice() : PERMS.filter(function (p) { return state.perms.indexOf(p) !== -1; });
    if (!granted.length) {
      section.appendChild(el("p", "muted", t("none")));
    } else {
      var list = document.createElement("ul");
      granted.forEach(function (p) { list.appendChild(el("li", null, p)); });
      section.appendChild(list);
    }
    if (state.root) section.appendChild(el("p", "muted", t("root")));
    return section;
  }

  function render() {
    app.textContent = "";
    if (!state.embedded) {
      app.appendChild(el("section", "card banner", t("standalone")));
      return;
    }
    if (!state.token) {
      app.appendChild(el("section", "card banner", t("loading")));
      return;
    }
    var wrap = el("div", "wrap");
    wrap.appendChild(header());
    wrap.appendChild(route() === "about" ? aboutView() : tasksView());
    app.appendChild(wrap);
    if (route() === "tasks") loadTasks();
  }

  if (state.embedded) post({ type: "olympus:ready" }, readyOrigin);
  render();
})();
