<template>
  <div class="skeleton-card" aria-hidden="true">
    <div class="skeleton skeleton-cover"></div>
    <div class="skeleton-body">
      <div class="skeleton skeleton-line w-80"></div>
      <div class="skeleton skeleton-line w-55"></div>
      <div class="skeleton skeleton-line w-100"></div>
      <div class="skeleton skeleton-line w-70"></div>
      <div class="skeleton-footer">
        <div class="skeleton skeleton-avatar"></div>
        <div class="skeleton skeleton-line w-30"></div>
        <div class="skeleton skeleton-line w-20"></div>
      </div>
    </div>
  </div>
</template>

<style scoped>
.skeleton-card {
  display: flex;
  flex-direction: column;
  height: 100%;
  overflow: hidden;
  border: 1px solid rgba(226, 232, 240, 0.85);
  border-radius: var(--radius-lg);
  background: var(--color-surface);
  box-shadow: var(--shadow-sm);
}

.skeleton-cover {
  aspect-ratio: 16 / 9;
  border-radius: 0;
}

.skeleton-body {
  display: flex;
  flex-direction: column;
  gap: 10px;
  padding: 18px;
}

.skeleton-line {
  height: 12px;
  border-radius: 6px;
}

.skeleton-line.w-20 {
  width: 20%;
}
.skeleton-line.w-30 {
  width: 30%;
}
.skeleton-line.w-55 {
  width: 55%;
}
.skeleton-line.w-70 {
  width: 70%;
}
.skeleton-line.w-80 {
  width: 80%;
}
.skeleton-line.w-100 {
  width: 100%;
}

.skeleton-footer {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-top: 12px;
  padding-top: 12px;
  border-top: 1px dashed var(--color-border);
}

.skeleton-avatar {
  width: 28px;
  height: 28px;
  flex-shrink: 0;
  border-radius: 50%;
}
</style>
