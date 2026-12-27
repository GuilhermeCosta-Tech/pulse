// Asks before destructive actions. In a file because the Content-Security-Policy forbids inline code.
document.addEventListener('submit', (event) => {
  const question = event.target.dataset.confirm;
  if (question && !window.confirm(question)) event.preventDefault();
});
