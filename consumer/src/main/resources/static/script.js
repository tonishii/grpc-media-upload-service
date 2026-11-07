
async function upload() {
  const file = document.getElementById("file").files[0];
  const status = document.getElementById("status");

  if (!file) {
    status.textContent = "Please select a file.";
    return;
  }

  const formData = new FormData();
  formData.append("file", file);

  status.textContent = "Uploading...";

  try {
    const response = await fetch("/api/media/upload", {
      method: "POST",
      body: formData
    });

    const result = await response.text();

    status.textContent = response.ok
      ? result
      : "Upload failed: " + result;

  } catch (error) {
    status.textContent = "Could not connect to server.";
  }
}
