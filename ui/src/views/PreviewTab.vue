<script lang="ts" setup>
import { Toast, VButton } from "@halo-dev/components";
import { computed, onBeforeUnmount, onMounted, ref, watch } from "vue";

interface RuleSummary {
  code: string;
  enabled: boolean;
  mode: string;
  title: string;
  heading: string;
  message: string;
  html: string;
}

interface Summary {
  enabled: boolean;
  fallbackMode: string;
  primaryColor: string;
  builtinTemplate: string;
  rules: RuleSummary[];
}

interface Draft {
  mode: "builtin" | "html";
  title: string;
  heading: string;
  message: string;
  html: string;
}

const PLUGIN_NAME = "custom-error-page";
const BASE = "/apis/console.api.errorpage.dogbone0714.github.io/v1alpha1/previews";
const JSON_CONFIG = `/apis/api.console.halo.run/v1alpha1/plugins/${PLUGIN_NAME}/json-config`;
const COMMON_CODES = [400, 401, 403, 404, 405, 408, 410, 429, 500, 502, 503, 504];
const PLACEHOLDERS = [
  "status",
  "reason",
  "title",
  "heading",
  "message",
  "path",
  "siteTitle",
  "homeUrl",
  "primaryColor",
  "details",
  "timestamp",
  "requestId",
  "homeButton",
  "detailsBlock",
];

// ---- 共用狀態 ----
const summary = ref<Summary>();
const code = ref(404);
const path = ref("/example/not-exist");
const device = ref<"desktop" | "mobile">("desktop");
const html = ref("");
const matched = ref("");
const mode = ref("");
const pluginEnabled = ref(true);
const loading = ref(false);
const error = ref("");

// ---- 編輯狀態 ----
const editing = ref(false);
const targetCode = ref("404");
const draft = ref<Draft>(emptyDraft());
const snapshot = ref(JSON.stringify(emptyDraft()));
const dirty = computed(() => JSON.stringify(draft.value) !== snapshot.value);
const saving = ref(false);
const editorRef = ref<HTMLTextAreaElement>();
let renderTimer: ReturnType<typeof setTimeout> | undefined;
let renderSeq = 0;

function emptyDraft(): Draft {
  return { mode: "html", title: "", heading: "", message: "", html: "" };
}

const codeOptions = computed(() => {
  const set = new Set<number>(COMMON_CODES);
  summary.value?.rules.forEach((rule) => {
    const n = Number(rule.code);
    if (Number.isInteger(n) && n >= 400 && n <= 599) set.add(n);
  });
  return [...set].sort((a, b) => a - b);
});

const targetOptions = computed(() => {
  const set = new Set<string>([String(code.value), `${Math.floor(code.value / 100)}xx`, "default"]);
  summary.value?.rules.forEach((rule) => set.add(rule.code.toLowerCase()));
  set.add(targetCode.value);
  return [...set];
});

const existingTarget = computed(() => findRule(targetCode.value));

const previewUrl = computed(
  () => `${BASE}/${code.value}?path=${encodeURIComponent(path.value || "/")}`,
);

const matchedLabel = computed(() => {
  if (editing.value) return `編輯中的草稿（儲存到規則「${targetCode.value}」）`;
  switch (matched.value) {
    case "builtin":
      return "沒有符合的規則，使用插件內建頁面";
    case "theme":
      return "沒有符合的規則，會交給主題處理";
    case "":
      return "-";
    default:
      return `規則「${matched.value}」`;
  }
});

function findRule(c: string) {
  return summary.value?.rules.find((r) => r.code.toLowerCase() === c.toLowerCase());
}

function validCode() {
  if (!Number.isInteger(code.value) || code.value < 400 || code.value > 599) {
    error.value = "狀態碼必須介於 400 到 599 之間";
    return false;
  }
  return true;
}

function xsrfHeaders(): Record<string, string> {
  const match = document.cookie.match(/(?:^|;\s*)XSRF-TOKEN=([^;]+)/);
  return match ? { "X-XSRF-TOKEN": decodeURIComponent(match[1]) } : {};
}

// ---- 載入資料 ----
async function loadSummary() {
  try {
    const res = await fetch(BASE, { credentials: "same-origin" });
    if (res.ok) summary.value = await res.json();
  } catch {
    // 摘要載入失敗不影響預覽
  }
}

async function loadPreview() {
  if (!validCode()) return;
  loading.value = true;
  error.value = "";
  try {
    const res = await fetch(previewUrl.value, { credentials: "same-origin" });
    if (!res.ok) {
      error.value = `載入失敗（HTTP ${res.status}）`;
      return;
    }
    html.value = await res.text();
    matched.value = res.headers.get("X-Error-Page-Matched") ?? "";
    mode.value = res.headers.get("X-Error-Page-Mode") ?? "";
    pluginEnabled.value = res.headers.get("X-Error-Page-Enabled") !== "false";
  } catch (e) {
    error.value = `載入失敗：${e instanceof Error ? e.message : String(e)}`;
  } finally {
    loading.value = false;
  }
}

async function renderDraft() {
  if (!validCode()) return;
  const seq = ++renderSeq;
  error.value = "";
  try {
    const res = await fetch(`${BASE}/${code.value}/render`, {
      method: "POST",
      credentials: "same-origin",
      headers: { "Content-Type": "application/json", ...xsrfHeaders() },
      body: JSON.stringify({ ...draft.value, path: path.value }),
    });
    if (seq !== renderSeq) return; // 已有較新的請求
    if (!res.ok) {
      error.value = `即時預覽失敗（HTTP ${res.status}）`;
      return;
    }
    html.value = await res.text();
  } catch (e) {
    if (seq === renderSeq) {
      error.value = `即時預覽失敗：${e instanceof Error ? e.message : String(e)}`;
    }
  }
}

function scheduleRender() {
  clearTimeout(renderTimer);
  renderTimer = setTimeout(renderDraft, 300);
}

function refresh() {
  loadSummary();
  if (editing.value) renderDraft();
  else loadPreview();
}

function openInNewTab() {
  window.open(previewUrl.value, "_blank", "noopener");
}

// ---- 編輯 ----
function loadDraftFromTarget() {
  const rule = existingTarget.value;
  if (rule) {
    draft.value = {
      mode: rule.mode === "html" ? "html" : "builtin",
      title: rule.title,
      heading: rule.heading,
      message: rule.message,
      html: rule.html || "",
    };
  } else {
    draft.value = { ...emptyDraft(), html: summary.value?.builtinTemplate ?? "" };
  }
  snapshot.value = JSON.stringify(draft.value);
}

function confirmDiscard() {
  return !dirty.value || window.confirm("目前的修改尚未儲存，確定要放棄嗎？");
}

async function startEditing() {
  if (!summary.value) await loadSummary();
  const exact = findRule(String(code.value));
  targetCode.value = exact ? exact.code : matched.value && !["builtin", "theme"].includes(matched.value)
    ? matched.value
    : String(code.value);
  loadDraftFromTarget();
  editing.value = true;
  renderDraft();
}

function stopEditing() {
  if (!confirmDiscard()) return;
  editing.value = false;
  loadPreview();
}

function onTargetChange(event: Event) {
  const select = event.target as HTMLSelectElement;
  if (!confirmDiscard()) {
    select.value = targetCode.value;
    return;
  }
  targetCode.value = select.value;
  loadDraftFromTarget();
  renderDraft();
}

function useBuiltinTemplate() {
  if (draft.value.html.trim() && !window.confirm("要以內建模板取代目前的 HTML 嗎？")) return;
  draft.value.html = summary.value?.builtinTemplate ?? "";
  draft.value.mode = "html";
}

function revertDraft() {
  if (!confirmDiscard()) return;
  loadDraftFromTarget();
  renderDraft();
}

function insertPlaceholder(name: string) {
  const el = editorRef.value;
  const text = `{{${name}}}`;
  if (!el) {
    draft.value.html += text;
    return;
  }
  const { selectionStart, selectionEnd, value } = el;
  draft.value.html = value.slice(0, selectionStart) + text + value.slice(selectionEnd);
  requestAnimationFrame(() => {
    el.focus();
    el.selectionStart = el.selectionEnd = selectionStart + text.length;
  });
}

function onEditorKeydown(event: KeyboardEvent) {
  if (event.key !== "Tab") return;
  event.preventDefault();
  const el = event.target as HTMLTextAreaElement;
  const { selectionStart, selectionEnd, value } = el;
  draft.value.html = value.slice(0, selectionStart) + "  " + value.slice(selectionEnd);
  requestAnimationFrame(() => {
    el.selectionStart = el.selectionEnd = selectionStart + 2;
  });
}

async function save() {
  if (saving.value) return;
  if (draft.value.mode === "html" && !draft.value.html.trim()) {
    Toast.warning("自訂 HTML 模式下 HTML 不可為空");
    return;
  }
  saving.value = true;
  try {
    const res = await fetch(JSON_CONFIG, { credentials: "same-origin" });
    if (!res.ok) throw new Error(`讀取設定失敗（HTTP ${res.status}）`);
    const config = (await res.json()) ?? {};
    const pages = (config.pages ??= {});
    const rules: Record<string, unknown>[] = Array.isArray(pages.rules) ? pages.rules : [];
    const next = {
      code: targetCode.value,
      enabled: true,
      mode: draft.value.mode,
      title: draft.value.title,
      heading: draft.value.heading,
      message: draft.value.message,
      html: draft.value.html,
    };
    const index = rules.findIndex(
      (r) => String(r.code ?? "").toLowerCase() === targetCode.value.toLowerCase(),
    );
    if (index >= 0) rules[index] = { ...rules[index], ...next };
    else rules.push(next);
    pages.rules = rules;

    const put = await fetch(JSON_CONFIG, {
      method: "PUT",
      credentials: "same-origin",
      headers: { "Content-Type": "application/json", ...xsrfHeaders() },
      body: JSON.stringify(config),
    });
    if (!put.ok) throw new Error(`儲存失敗（HTTP ${put.status}）`);
    snapshot.value = JSON.stringify(draft.value);
    await loadSummary();
    Toast.success(`已儲存到規則「${targetCode.value}」`);
  } catch (e) {
    Toast.error(e instanceof Error ? e.message : String(e));
  } finally {
    saving.value = false;
  }
}

function onGlobalKeydown(event: KeyboardEvent) {
  if (editing.value && (event.ctrlKey || event.metaKey) && event.key.toLowerCase() === "s") {
    event.preventDefault();
    save();
  }
}

function onBeforeUnload(event: BeforeUnloadEvent) {
  if (editing.value && dirty.value) {
    event.preventDefault();
    event.returnValue = "";
  }
}

watch(
  draft,
  () => {
    if (editing.value) scheduleRender();
  },
  { deep: true },
);

watch(code, () => {
  if (editing.value) scheduleRender();
  else loadPreview();
});

watch(path, () => {
  if (editing.value) scheduleRender();
});

onMounted(() => {
  refresh();
  window.addEventListener("keydown", onGlobalKeydown);
  window.addEventListener("beforeunload", onBeforeUnload);
});

onBeforeUnmount(() => {
  clearTimeout(renderTimer);
  window.removeEventListener("keydown", onGlobalKeydown);
  window.removeEventListener("beforeunload", onBeforeUnload);
});
</script>

<template>
  <div class="ep-preview">
    <div class="ep-toolbar">
      <label class="ep-field">
        <span>狀態碼</span>
        <select v-model.number="code">
          <option v-for="c in codeOptions" :key="c" :value="c">{{ c }}</option>
        </select>
      </label>
      <label class="ep-field">
        <span>自訂狀態碼</span>
        <input
          type="number"
          min="400"
          max="599"
          :value="code"
          @change="code = Number(($event.target as HTMLInputElement).value)"
        />
      </label>
      <label class="ep-field ep-field--grow">
        <span>模擬路徑</span>
        <input v-model="path" type="text" @keyup.enter="refresh" />
      </label>
      <div class="ep-segment">
        <button type="button" :class="{ active: device === 'desktop' }" @click="device = 'desktop'">
          桌面
        </button>
        <button type="button" :class="{ active: device === 'mobile' }" @click="device = 'mobile'">
          手機
        </button>
      </div>
      <VButton :loading="loading" @click="refresh">重新整理</VButton>
      <VButton v-if="!editing" type="secondary" @click="openInNewTab">在新分頁開啟</VButton>
      <VButton v-if="!editing" type="primary" @click="startEditing">編輯 HTML</VButton>
      <VButton v-else @click="stopEditing">結束編輯</VButton>
    </div>

    <div v-if="!pluginEnabled" class="ep-alert ep-alert--warn">
      插件的總開關目前是關閉的，前台不會顯示這個頁面。
    </div>
    <div v-if="error" class="ep-alert ep-alert--error">{{ error }}</div>

    <div class="ep-meta">
      <span>套用：{{ matchedLabel }}</span>
      <span v-if="!editing && mode && matched !== 'theme'">
        模式：{{ mode === "html" ? "完全自訂 HTML" : "內建樣式" }}
      </span>
      <span v-if="!editing">預覽使用已儲存的設定，修改設定後請先儲存再重新整理。</span>
      <span v-else>編輯內容會即時預覽；主色、網站標題等沿用已儲存的設定。</span>
    </div>

    <div class="ep-body" :class="{ 'ep-body--editing': editing }">
      <section v-if="editing" class="ep-editor">
        <div class="ep-editor-row">
          <label class="ep-field">
            <span>儲存到規則</span>
            <select :value="targetCode" @change="onTargetChange">
              <option v-for="t in targetOptions" :key="t" :value="t">
                {{ t }}{{ findRule(t) ? "" : "（新增）" }}
              </option>
            </select>
          </label>
          <div class="ep-segment">
            <button
              type="button"
              :class="{ active: draft.mode === 'html' }"
              @click="draft.mode = 'html'"
            >
              自訂 HTML
            </button>
            <button
              type="button"
              :class="{ active: draft.mode === 'builtin' }"
              @click="draft.mode = 'builtin'"
            >
              內建樣式
            </button>
          </div>
        </div>

        <label class="ep-field">
          <span>網頁標題（&lt;title&gt;）</span>
          <input v-model="draft.title" type="text" placeholder="留空使用預設" />
        </label>
        <label class="ep-field">
          <span>主標題（變數 heading）</span>
          <input v-model="draft.heading" type="text" placeholder="留空使用預設" />
        </label>
        <label class="ep-field">
          <span>說明訊息（變數 message）</span>
          <textarea v-model="draft.message" rows="2" placeholder="留空使用預設" />
        </label>

        <template v-if="draft.mode === 'html'">
          <div class="ep-field">
            <span>插入變數</span>
            <div class="ep-chips">
              <button
                v-for="p in PLACEHOLDERS"
                :key="p"
                type="button"
                class="ep-chip"
                @click="insertPlaceholder(p)"
              >
                {{ p }}
              </button>
            </div>
          </div>
          <label class="ep-field ep-field--editor">
            <span>
              HTML
              <a class="ep-link" href="javascript:void(0)" @click="useBuiltinTemplate">
                以內建模板為起點
              </a>
            </span>
            <textarea
              ref="editorRef"
              v-model="draft.html"
              class="ep-code"
              spellcheck="false"
              placeholder="<!DOCTYPE html> ..."
              @keydown="onEditorKeydown"
            />
          </label>
        </template>
        <p v-else class="ep-hint">內建樣式模式只需填寫上方文字，版面由插件提供。</p>

        <div class="ep-editor-actions">
          <span class="ep-status">{{ dirty ? "● 尚未儲存" : "已儲存" }}</span>
          <VButton :disabled="!dirty" @click="revertDraft">還原</VButton>
          <VButton type="primary" :loading="saving" @click="save">儲存（Ctrl+S）</VButton>
        </div>
        <p v-if="existingTarget && !existingTarget.enabled" class="ep-hint">
          此規則目前是停用的，儲存後會自動啟用。
        </p>
      </section>

      <div class="ep-stage">
        <iframe
          class="ep-frame"
          :class="{ 'ep-frame--mobile': device === 'mobile' }"
          :srcdoc="html"
          sandbox="allow-scripts"
          title="錯誤頁面預覽"
        />
      </div>
    </div>
  </div>
</template>

<style scoped>
.ep-preview {
  padding: 16px;
}
.ep-toolbar,
.ep-editor-row {
  display: flex;
  flex-wrap: wrap;
  align-items: flex-end;
  gap: 12px;
}
.ep-field {
  display: flex;
  flex-direction: column;
  gap: 4px;
  font-size: 12px;
  color: #6b7280;
}
.ep-field--grow {
  flex: 1;
  min-width: 200px;
}
.ep-field select,
.ep-field input,
.ep-field textarea {
  padding: 6px 10px;
  font-size: 14px;
  color: #111827;
  border: 1px solid #d1d5db;
  border-radius: 6px;
  background: #fff;
}
.ep-field select,
.ep-field input {
  height: 36px;
}
.ep-field input[type="number"] {
  width: 110px;
}
.ep-segment {
  display: inline-flex;
  border: 1px solid #d1d5db;
  border-radius: 6px;
  overflow: hidden;
}
.ep-segment button {
  height: 34px;
  padding: 0 14px;
  font-size: 14px;
  background: #fff;
  border: 0;
  cursor: pointer;
}
.ep-segment button.active {
  background: #111827;
  color: #fff;
}
.ep-alert {
  margin-top: 12px;
  padding: 8px 12px;
  border-radius: 6px;
  font-size: 14px;
}
.ep-alert--warn {
  background: #fffbeb;
  color: #92400e;
}
.ep-alert--error {
  background: #fef2f2;
  color: #b91c1c;
}
.ep-meta {
  display: flex;
  flex-wrap: wrap;
  gap: 16px;
  margin-top: 12px;
  font-size: 13px;
  color: #6b7280;
}
.ep-body {
  margin-top: 12px;
}
.ep-body--editing {
  display: grid;
  grid-template-columns: minmax(0, 1fr) minmax(0, 1fr);
  gap: 16px;
}
@media (max-width: 1100px) {
  .ep-body--editing {
    grid-template-columns: minmax(0, 1fr);
  }
}
.ep-editor {
  display: flex;
  flex-direction: column;
  gap: 12px;
  min-width: 0;
}
.ep-field--editor {
  flex: 1;
}
.ep-code {
  min-height: 420px;
  flex: 1;
  font: 13px/1.6 ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
  white-space: pre;
  tab-size: 2;
  resize: vertical;
}
.ep-chips {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}
.ep-chip {
  padding: 2px 8px;
  font: 12px ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
  color: #374151;
  background: #f3f4f6;
  border: 1px solid #e5e7eb;
  border-radius: 999px;
  cursor: pointer;
}
.ep-chip:hover {
  background: #e5e7eb;
}
.ep-link {
  margin-left: 8px;
  color: #4f46e5;
}
.ep-hint {
  margin: 0;
  font-size: 13px;
  color: #6b7280;
}
.ep-editor-actions {
  display: flex;
  align-items: center;
  justify-content: flex-end;
  gap: 8px;
}
.ep-status {
  margin-right: auto;
  font-size: 13px;
  color: #6b7280;
}
.ep-stage {
  display: flex;
  justify-content: center;
  padding: 16px;
  background: #f3f4f6;
  border-radius: 8px;
  min-width: 0;
}
.ep-frame {
  width: 100%;
  height: 640px;
  border: 1px solid #e5e7eb;
  border-radius: 8px;
  background: #fff;
}
.ep-frame--mobile {
  width: 375px;
  max-width: 100%;
  height: 720px;
}
</style>
