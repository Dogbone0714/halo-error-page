<script lang="ts" setup>
import { VButton } from "@halo-dev/components";
import { computed, onMounted, ref, watch } from "vue";

interface RuleSummary {
  code: string;
  enabled: boolean;
  mode: string;
}

interface Summary {
  enabled: boolean;
  fallbackMode: string;
  rules: RuleSummary[];
}

const BASE = "/apis/console.api.errorpage.dogbone0714.github.io/v1alpha1/previews";

const COMMON_CODES = [400, 401, 403, 404, 405, 408, 410, 429, 500, 502, 503, 504];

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

const codeOptions = computed(() => {
  const set = new Set<number>(COMMON_CODES);
  summary.value?.rules.forEach((rule) => {
    const n = Number(rule.code);
    if (Number.isInteger(n) && n >= 400 && n <= 599) set.add(n);
  });
  return [...set].sort((a, b) => a - b);
});

const previewUrl = computed(
  () => `${BASE}/${code.value}?path=${encodeURIComponent(path.value || "/")}`,
);

const matchedLabel = computed(() => {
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

async function loadSummary() {
  try {
    const res = await fetch(BASE, { credentials: "same-origin" });
    if (res.ok) summary.value = await res.json();
  } catch {
    // 摘要載入失敗不影響預覽
  }
}

async function loadPreview() {
  if (!Number.isInteger(code.value) || code.value < 400 || code.value > 599) {
    error.value = "狀態碼必須介於 400 到 599 之間";
    return;
  }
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

function refresh() {
  loadSummary();
  loadPreview();
}

function openInNewTab() {
  window.open(previewUrl.value, "_blank", "noopener");
}

watch(code, loadPreview);
onMounted(refresh);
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
        <input v-model="path" type="text" @keyup.enter="loadPreview" />
      </label>
      <div class="ep-segment">
        <button
          type="button"
          :class="{ active: device === 'desktop' }"
          @click="device = 'desktop'"
        >
          桌面
        </button>
        <button
          type="button"
          :class="{ active: device === 'mobile' }"
          @click="device = 'mobile'"
        >
          手機
        </button>
      </div>
      <VButton :loading="loading" @click="refresh">重新整理</VButton>
      <VButton type="secondary" @click="openInNewTab">在新分頁開啟</VButton>
    </div>

    <div v-if="!pluginEnabled" class="ep-alert ep-alert--warn">
      插件的總開關目前是關閉的，前台不會顯示這個頁面。
    </div>
    <div v-if="error" class="ep-alert ep-alert--error">{{ error }}</div>

    <div class="ep-meta">
      <span>套用：{{ matchedLabel }}</span>
      <span v-if="mode && matched !== 'theme'">
        模式：{{ mode === "html" ? "完全自訂 HTML" : "內建樣式" }}
      </span>
      <span>預覽使用已儲存的設定，修改設定後請先儲存再重新整理。</span>
    </div>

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
</template>

<style scoped>
.ep-preview {
  padding: 16px;
}
.ep-toolbar {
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
.ep-field input {
  height: 36px;
  padding: 0 10px;
  font-size: 14px;
  color: #111827;
  border: 1px solid #d1d5db;
  border-radius: 6px;
  background: #fff;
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
.ep-stage {
  display: flex;
  justify-content: center;
  margin-top: 12px;
  padding: 16px;
  background: #f3f4f6;
  border-radius: 8px;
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
  height: 720px;
}
</style>
