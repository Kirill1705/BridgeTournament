# Распознавание карт по фото

Эксперимент запускается отдельно от Telegram-бота. Нужен исходный архив с папками `cards/raw_cards/` и `cards/test_data/`. Имена исходных снимков и порядок карт на них заданы в `generate.py` для этой колоды.

Из корня репозитория, в окружении Python с зависимостями из `requirements.txt`:

```sh
work=.tmp/card-recognition
archive=/path/to/bridge-photos.zip
python scripts/card-recognition/generate.py prepare "$archive" "$work/assets"
python scripts/card-recognition/generate.py generate "$work/assets" "$work/train" --count 1800 --seed 274
python scripts/card-recognition/generate.py generate "$work/assets" "$work/val" --count 240 --seed 916
python scripts/card-recognition/generate.py generate "$work/assets" "$work/previews" --count 2 --size 1050 --seed 47 --preview
python scripts/card-recognition/train.py "$work/train" "$work/val" "$work/model" --threads 6
python scripts/card-recognition/evaluate.py "$archive" "$work/model/cards.onnx" "$work/model/history.jsonl" "$work/report" --validation "$work/val"
```

Генератор сохраняет JPEG и аннотации в `labels.jsonl`. Уголок попадает в разметку, если видны и номинал, и масть. Один класс карты может встречаться в нескольких видимых уголках. Лучший чекпойнт выбирается по F1 на синтетической валидации при пороге 0,27. Перед проверкой на реальных фото итоговый порог подбирается по F1 на том же синтетическом наборе.

`test_hands.json` содержит визуально сверенные руки. Для двух повреждённых фото известна только видимая часть руки. Они входят в подсчёт кандидатов и полноту по известной части, а точное совпадение руки и precision/F1 считаются по полной разметке. У кадров `wrong_data` проверяется, ошибочно ли 13 уникальных предсказаний образуют кандидат на подтверждение. Запись распознанной руки в бота в эксперименте отсутствует.

На выходе получаются модель `cards.onnx`, спецификация входа и выхода `model-spec.json`, графики, итоговые метрики и предсказания по каждому реальному кадру.

`barcode_probe.py generate` создаёт копию валидационного набора со стёртыми штрихкодами. Используй те же размер, seed и число кадров, что и у исходной валидации. `barcode_probe.py score` проверяет совпадение разметки и сравнивает обе версии кадров при выбранном ранее пороге. Тестовые фотографии в эксперименте со штрихкодами не используются.

## YOLO на отдельных уголках

Для этого эксперимента нужны архив WINSYM с папками `user-photos/` и `catalogue/`, архив цифровой колоды с PNG в корне и каталог фоновых JPEG. Имена PNG обозначают карту, например `AS.png` или `TD.png` для десятки бубен. В эксперименте использованы 52 уголка с фото WINSYM, четыре уголка из каталога Jannersten и 52 уголка цифровой колоды English pattern. Реальные фоны берутся из `raw_cards/backgrounds` через команду `prepare` выше.

В окружении для обучения с установленным PyTorch для CUDA добавь Ultralytics командой `python -m pip install ultralytics==8.4.220`.

```sh
work=.tmp/card-recognition
python scripts/card-recognition/generate_corners.py "$work/grimaud-winsym/grimaud-winsym-corners.zip" "$work/digital-corners/52-card-corners.zip" "$work/assets/backgrounds" "$work/corner-data" --extended-paper
python scripts/card-recognition/train_corner_yolo.py "$work/corner-data/data.yaml" "$work/corner-run" --weights yolo11s.pt
python scripts/card-recognition/evaluate_corners.py "$work/corner-run/weights/best.onnx" "$work/corner-data" "$archive" "$work/corner-score" --model-name YOLO11s
```

Обе модели обучались с PyTorch 2.9.1 по 40 эпох при размере входа 768×768. Для второго запуска выбери новый каталог и передай `--weights yolo11m.pt --batch 8`. При проверке укажи экспортированные веса этого запуска и `--model-name YOLO11m`.

Для нового набора с компактными уголками укажи другой каталог и опусти `--extended-paper`. Генератор оставит одинаковые поля бумаги со всех сторон, около 6% высоты знаков или минимум 2 пикселя до поворота. Флаг `--extended-paper` воспроизводит широкие поля из эксперимента выше.

Чтобы обучить YOLO11l только на цифровой колоде, передай генератору три пути. Для входа 768×768 параметр `--min-corner-px 32` задаёт минимальную высоту шаблона до поворота и минимальную большую сторону итоговой рамки номинала и масти.

```sh
python scripts/card-recognition/generate_corners.py "$work/digital-corners/52-card-corners.zip" "$work/assets/backgrounds" "$work/corner-data-digital-32" --min-corner-px 32
python scripts/card-recognition/train_corner_yolo.py "$work/corner-data-digital-32/data.yaml" "$work/corner-digital-yolo11l" --weights yolo11l.pt --batch 8
```

Генератор записывает рамку для каждого видимого уголка. При оценке повторные распознавания одного номинала и масти считаются одной картой. Порог выбирается по синтетической валидации, затем считается число полностью совпавших рук и F1 по картам на реальных фото. Для графика сравнения можно передать `--baseline` с путём к `metrics.json` прошлой YOLO.

В `metrics.json` поле `ordinary_known_hand_size` показывает дополнительный результат для обычных фото заведомо полных рук. Для каждой уникальной карты берётся максимальная уверенность среди её уголков, затем остаётся до 13 карт с наибольшей уверенностью. При меньшем числе распознанных карт рука остаётся неполной.

## Сравнение двух сфотографированных колод на YOLO11m

Для разбросанных уголков нужен архив с 52 прозрачными PNG в каждой из папок `old/` и `new/`. Для вееров используются выправленные фотографии лицевых сторон обеих колод. В одном веере все карты берутся из одной колоды. В 85% случаев карты накладываются по часовой стрелке от дальней к открытой передней карте. Оставшиеся веера раскрываются в обратную сторону. Фотографии фонов для обоих наборов берутся из `raw_cards/backgrounds/`.

```sh
pair="$work/two-deck-experiment"
python scripts/card-recognition/generate_corners.py "$work/winsym-two-photographed-decks/104-card-corners.zip" "$work/assets/backgrounds" "$pair/corners" --photographed-decks --min-corner-px 32
python scripts/card-recognition/prepare_fan_assets.py /path/to/rectified "$work/winsym-two-photographed-decks" "$pair/fans/assets"
python scripts/card-recognition/generate_fans.py "$pair/fans/assets" "$work/assets/backgrounds" "$pair/fans/dataset" --min-corner-px 32
python scripts/card-recognition/train_corner_yolo.py "$pair/corners/data.yaml" "$pair/runs/corners" --weights yolo11m.pt --batch 8
python scripts/card-recognition/train_corner_yolo.py "$pair/fans/dataset/data.yaml" "$pair/runs/fans" --weights yolo11m.pt --batch 8
```

Оба запуска начинают с одних исходных весов COCO. На каждый приходится 3200 обучающих и 320 валидационных изображений размером 768×768. Нижняя граница 32 пикселя относится к длинной стороне рамки номинала и масти после рендера. Аугментации YOLO могут дополнительно менять масштаб.

Для смешанного запуска берутся 1600 изображений уголков и 1600 вееров из обучающих выборок. Валидация собирается из 160 изображений каждого типа из исходных валидационных выборок.

```sh
python scripts/card-recognition/assemble_mixed.py "$pair/corners" "$pair/fans/dataset" "$pair/mixed/dataset"
python scripts/card-recognition/train_corner_yolo.py "$pair/mixed/dataset/data.yaml" "$pair/runs/mixed" --weights yolo11m.pt --batch 8
```
