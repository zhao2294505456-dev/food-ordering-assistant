<script setup lang="ts">
defineProps<{ disabled?: boolean }>()
const emit = defineEmits<{ activate: [] }>()
function activate(disabled?: boolean) { if (!disabled) emit('activate') }
function keyboardActivate(event: KeyboardEvent, disabled?: boolean) {
  if (!event.repeat) activate(disabled)
}
</script>

<template>
  <button role="button" :tabindex="disabled ? -1 : 0" :aria-disabled="!!disabled" :disabled="disabled"
    @tap="activate(disabled)" @keydown.enter.prevent="keyboardActivate($event, disabled)" @keydown.space.prevent="keyboardActivate($event, disabled)"><slot /></button>
</template>
