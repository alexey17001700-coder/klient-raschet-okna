const widthInput = document.querySelector("#widthInput");
const heightInput = document.querySelector("#heightInput");
const profileSelect = document.querySelector("#profileSelect");
const glassSelect = document.querySelector("#glassSelect");
const mosquitoCheck = document.querySelector("#mosquitoCheck");
const sillCheck = document.querySelector("#sillCheck");
const windowFrame = document.querySelector("#windowFrame");
const windowSash = document.querySelector("#windowSash");
const quantityLabel = document.querySelector("#quantity");

let construction = { price: 4200, name: "1 створка" };
let color = { price: 0, name: "Белый" };
let quantity = 1;

const formatPrice = (value) =>
  new Intl.NumberFormat("ru-RU").format(Math.round(value)) + " ₽";

function clampDimension(input, min, max) {
  let value = Number(input.value);
  if (!value) value = min;
  value = Math.max(min, Math.min(max, value));
  input.value = value;
  return value;
}

function calculate() {
  const width = clampDimension(widthInput, 400, 3000);
  const height = clampDimension(heightInput, 400, 2400);

  const area = (width / 1000) * (height / 1000);
  const baseProfile = 14500;
  const areaPrice = area * 5200;
  const constructionPrice = construction.price;
  const profilePrice = Number(profileSelect.value);
  const glassPrice = Number(glassSelect.value);
  const colorPrice = color.price;
  const mosquitoPrice = mosquitoCheck.checked ? Number(mosquitoCheck.value) : 0;
  const sillPrice = sillCheck.checked ? Number(sillCheck.value) : 0;

  const base = (baseProfile + areaPrice) * quantity;
  const extras = (constructionPrice + profilePrice + glassPrice + colorPrice + mosquitoPrice + sillPrice) * quantity;

  document.querySelector("#basePrice").textContent = formatPrice(base);
  document.querySelector("#extraPrice").textContent = formatPrice(extras);
  document.querySelector("#totalPrice").textContent = formatPrice(base + extras);
  document.querySelector("#previewWidth").textContent = `${width} мм`;
  document.querySelector("#previewHeight").textContent = `${height} мм`;
  quantityLabel.textContent = quantity;

  const profileName = profileSelect.selectedOptions[0].dataset.name;
  const glassName = glassSelect.selectedOptions[0].dataset.name;
  document.querySelector("#configName").textContent =
    `${profileName}, ${glassName.toLowerCase()}, ${color.name.toLowerCase()}`;

  const previewWidth = 150 + ((width - 400) / 2600) * 38;
  const previewHeight = 180 + ((height - 400) / 2000) * 35;
  windowFrame.style.width = `${previewWidth}px`;
  windowFrame.style.height = `${previewHeight}px`;

  windowFrame.style.background = color.name === "Белый"
    ? "#dfe4e7"
    : color.name === "Антрацит"
      ? "#697075"
      : "#a99278";
}

document.querySelectorAll("#constructionOptions .option-card").forEach((button) => {
  button.addEventListener("click", () => {
    document.querySelectorAll("#constructionOptions .option-card").forEach((item) => item.classList.remove("active"));
    button.classList.add("active");
    construction = {
      price: Number(button.dataset.price),
      name: button.querySelector("span").textContent
    };
    windowSash.className = `window-sash ${button.dataset.construction === "double" ? "double" : "one-sash"}`;
    windowSash.querySelectorAll(".window-glass").forEach((glass, index) => {
      if (index > 0) glass.remove();
    });
    if (button.dataset.construction === "double") {
      const secondGlass = document.createElement("div");
      secondGlass.className = "window-glass";
      windowSash.insertBefore(secondGlass, windowSash.querySelector(".handle"));
    }
    calculate();
  });
});

document.querySelectorAll("#colorOptions .color-option").forEach((button) => {
  button.addEventListener("click", () => {
    document.querySelectorAll("#colorOptions .color-option").forEach((item) => item.classList.remove("active"));
    button.classList.add("active");
    color = {
      price: Number(button.dataset.price),
      name: button.dataset.name
    };
    calculate();
  });
});

[widthInput, heightInput, profileSelect, glassSelect, mosquitoCheck, sillCheck].forEach((element) => {
  element.addEventListener("change", calculate);
  element.addEventListener("input", calculate);
});

document.querySelector("#minusQuantity").addEventListener("click", () => {
  quantity = Math.max(1, quantity - 1);
  calculate();
});

document.querySelector("#plusQuantity").addEventListener("click", () => {
  quantity = Math.min(99, quantity + 1);
  calculate();
});

document.querySelector("#resetButton").addEventListener("click", () => {
  widthInput.value = 1200;
  heightInput.value = 1400;
  profileSelect.selectedIndex = 0;
  glassSelect.selectedIndex = 0;
  mosquitoCheck.checked = false;
  sillCheck.checked = false;
  quantity = 1;
  document.querySelector("#constructionOptions [data-construction='sash']").click();
  document.querySelector("#colorOptions [data-name='Белый']").click();
  calculate();
});

const dialog = document.querySelector("#orderDialog");
document.querySelector("#orderButton").addEventListener("click", () => dialog.showModal());
document.querySelector("#closeDialog").addEventListener("click", () => dialog.close());
dialog.addEventListener("click", (event) => {
  if (event.target === dialog) dialog.close();
});

document.querySelector("#orderForm").addEventListener("submit", (event) => {
  event.preventDefault();
  dialog.close();
  const toast = document.querySelector("#toast");
  toast.classList.add("show");
  event.currentTarget.reset();
  window.setTimeout(() => toast.classList.remove("show"), 3200);
});
