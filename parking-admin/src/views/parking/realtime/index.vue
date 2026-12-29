<template><span>正在打开进出记录…</span></template>
<script setup lang="ts">
defineOptions({ name: 'ParkingRealtime' })
const router = useRouter()
onMounted(() => router.replace({ path: '/parking/sessions/passage', query: router.currentRoute.value.query }))
</script>
