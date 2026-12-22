# AI Answer Sheet Evaluator

A desktop app that checks scanned, handwritten answer sheets with Google Gemini.

Add the question paper, the answer key and the students' answer sheets. The AI suggests marks and
feedback, the teacher reviews them, and the app makes a checked PDF for each student.

> **Use sample sheets, not real students' sheets.** Google may use data sent through the free Gemini
> plan to improve its models.

## Install

You need a free Gemini API key from https://aistudio.google.com/apikey. You don't need Java.

**[Download the latest version](https://github.com/TheYashverma18/ai-answer-sheet-evaluator/releases/latest)**

### Windows

1. Download `AI-Answer-Sheet-Evaluator.zip`, right-click it and choose **Extract All**.
2. Double-click `Install.bat` and paste your API key.
3. Open the app from your Desktop.

### Mac

1. Download `AI-Answer-Sheet-Evaluator-Mac.zip` and double-click it to unzip.
2. Drag the app into **Applications**.
3. Double-click `Set API Key.command` and paste your API key.
4. Open the app from Applications.

If your Mac blocks the app or the key file, go to **System Settings → Privacy & Security** and click
**Open Anyway**. You only do this once for each.

## How to use it

1. **Exams:** create an exam and add the question paper and answer key PDFs.
2. **Rubric:** check the marking scheme the AI wrote, then approve it.
3. **Batch:** add the answer sheet PDFs and press **Start**.
4. **Review:** check the marks, change anything that is wrong, then approve to get the checked PDF.
5. **Analytics:** see the class results and export the marks to Excel.

## Good to know

- The AI can make mistakes, so always review the marks.
- The free Gemini plan allows only a few sheets a day. The app pauses at the limit and continues by
  itself later.

## Run from the source code

You need JDK 21 and a `GEMINI_API_KEY` environment variable.

```
.\mvnw.cmd compile javafx:run     (Windows)
./mvnw compile javafx:run         (Mac)
```

Made with Java 21, JavaFX, LangChain4j, PDFBox, Apache POI and H2.

## License

[MIT](LICENSE). Built as a college group project.
