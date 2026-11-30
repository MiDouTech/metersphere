<template>
  <span class="asset-column-heading">
    <span class="asset-column-label"><slot /></span>
    <span
      class="asset-column-resizer"
      role="separator"
      tabindex="0"
      aria-orientation="vertical"
      :aria-label="`调整${label}列宽`"
      :aria-valuemin="80"
      :aria-valuemax="1600"
      :aria-valuenow="Math.round(width)"
      @pointerdown="start"
      @pointermove="move"
      @pointerup="stop"
      @pointercancel="stop"
      @lostpointercapture="drag = undefined"
      @click.stop
      @dblclick.stop="publish(initialWidth)"
      @keydown="resizeKey"
    />
  </span>
</template>

<script setup lang="ts">
  import { ref, watch } from 'vue';

  import useAppStore from '@/store/modules/app';
  import useUserStore from '@/store/modules/user';

  const props = defineProps<{ label: string; width: number; initialWidth: number; preferenceKey?: string }>();
  const emit = defineEmits<{ (event: 'resize', width: number): void }>();
  const drag = ref<{ x: number; width: number; pointer: number }>();
  const app = useAppStore();
  const user = useUserStore();
  const storageKey = () =>
    `asset-native-width:${encodeURIComponent(String(user.id))}:${encodeURIComponent(app.currentOrgId)}:${
      props.preferenceKey
    }`;
  watch(
    [() => props.preferenceKey, () => app.currentOrgId, () => user.id],
    () => {
      if (!props.preferenceKey || typeof window === 'undefined') return;
      try {
        const value = Number(localStorage.getItem(storageKey()));
        emit('resize', Number.isFinite(value) && value >= 80 && value <= 1600 ? value : props.initialWidth);
      } catch {
        emit('resize', props.initialWidth);
      }
    },
    { immediate: true }
  );
  function publish(width: number) {
    emit('resize', width);
    if (!props.preferenceKey || typeof window === 'undefined') return;
    try {
      localStorage.setItem(storageKey(), String(width));
    } catch {
      /* Layout remains usable without saved preferences. */
    }
  }
  const clamp = (value: number) => Math.max(80, Math.min(1600, Math.round(value)));
  function start(event: PointerEvent) {
    if (event.button !== 0) return;
    event.preventDefault();
    event.stopPropagation();
    drag.value = { x: event.clientX, width: props.width, pointer: event.pointerId };
    (event.currentTarget as HTMLElement).setPointerCapture(event.pointerId);
  }
  function move(event: PointerEvent) {
    if (drag.value?.pointer === event.pointerId) publish(clamp(drag.value.width + event.clientX - drag.value.x));
  }
  function stop(event: PointerEvent) {
    const target = event.currentTarget as HTMLElement;
    if (target.hasPointerCapture(event.pointerId)) target.releasePointerCapture(event.pointerId);
    drag.value = undefined;
  }
  function resizeKey(event: KeyboardEvent) {
    if (!['ArrowLeft', 'ArrowRight', 'Home'].includes(event.key)) return;
    event.preventDefault();
    event.stopPropagation();
    const step = event.shiftKey ? 40 : 10;
    publish(
      event.key === 'Home' ? props.initialWidth : clamp(props.width + (event.key === 'ArrowLeft' ? -step : step))
    );
  }
</script>

<style scoped>
  /* Arco title spans must fill their column rather than shrink to the label. */
  :global(.asset-resizable-table .arco-table-th > .arco-table-cell) {
    display: flex;
    width: 100%;
    box-sizing: border-box;
  }
  :global(.asset-resizable-table .arco-table-th-title) {
    width: 100%;
    min-width: 0;
    flex: 1;
  }
  .asset-column-heading {
    position: relative;
    display: block;
    width: 100%;
    min-width: 0;
    flex: 1;
    padding-inline-end: 8px;
  }
  .asset-column-label {
    display: block;
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
  }
  .asset-column-resizer {
    position: absolute;
    inset-block: 0;
    inset-inline-end: -16px;
    z-index: 2;
    width: 14px;
    cursor: col-resize;
    touch-action: pan-y;
  }
  .asset-column-resizer::after {
    position: absolute;
    width: 2px;
    height: 18px;
    background: var(--color-border-3);
    inset-block-start: 50%;
    inset-inline-end: 0;
    transform: translateY(-50%);
    content: '';
  }
  .asset-column-resizer:hover::after,
  .asset-column-resizer:focus-visible::after {
    background: rgb(var(--primary-6));
  }
  .asset-column-resizer:focus-visible {
    outline: 2px solid rgb(var(--primary-6));
    outline-offset: 1px;
  }
</style>
