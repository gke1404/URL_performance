import org.openqa.selenium.*;
import org.openqa.selenium.chrome.ChromeDriver;
import org.openqa.selenium.chrome.ChromeOptions;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.transform.Transformer;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;
import java.io.*;
import java.net.URL;
import java.net.URLConnection;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.*;

public class URLStatusChecker {
    private static final Set<String> visited = ConcurrentHashMap.newKeySet();
    private static final List<String> finalUrls = Collections.synchronizedList(new ArrayList<>());
    private static final int THREAD_COUNT = 10;

    public static void main(String[] args) throws Exception {
        String rootSitemap = "https://www.ssbeauty.in/sitemap_pdp.xml";
        String statusReportFile = "pdp_url_status_report.csv";
        System.out.println("Starting sitemap crawler and URL checker...\n");

        List<String[]> logEntries = Collections.synchronizedList(new ArrayList<>());

        try {
            crawlSitemap(rootSitemap);
            System.out.println("Sitemap crawl complete. Total URLs: " + finalUrls.size());

            generateStatusReportParallel(finalUrls, statusReportFile, logEntries);

            writeJsonReport("pdp_url_status_report.json", logEntries);
            writeXmlReport("pdp_url_status_report.xml", logEntries);
            writeHtmlReport("pdp_url_status_report.html", logEntries);
        } catch (Exception e) {
            System.err.println("Error during main execution: " + e.getMessage());
            e.printStackTrace();
        }
    }

    public static void crawlSitemap(String sitemapUrl) throws Exception {
        if (!visited.add(sitemapUrl)) return;

        System.out.println("Crawling: " + sitemapUrl);
        try {
            DocumentBuilderFactory dbFactory = DocumentBuilderFactory.newInstance();
            dbFactory.setNamespaceAware(true);
            DocumentBuilder dBuilder = dbFactory.newDocumentBuilder();

            URLConnection conn = new URL(sitemapUrl).openConnection();
            conn.setConnectTimeout(5000);
            conn.setReadTimeout(10000);
            InputStream stream = conn.getInputStream();

            Document doc = dBuilder.parse(stream);
            doc.getDocumentElement().normalize();

            NodeList locTags = doc.getElementsByTagNameNS("*", "loc");

            for (int i = 0; i < locTags.getLength(); i++) {
                String url = locTags.item(i).getTextContent().trim();
                if (url.endsWith(".xml")) {
                    crawlSitemap(url);
                } else {
                    finalUrls.add(url);
                }
            }
        } catch (Exception e) {
            System.err.println("Failed to load sitemap: " + sitemapUrl);
            e.printStackTrace();
        }
    }

    public static void generateStatusReportParallel(List<String> urls, String csvFile, List<String[]> logEntries) throws Exception {
        ExecutorService executor = Executors.newFixedThreadPool(THREAD_COUNT);
        Map<String, Integer> statusCount = new ConcurrentHashMap<>();

        FileWriter fw = new FileWriter(csvFile);
        PrintWriter pw = new PrintWriter(fw);
        pw.println("Timestamp,URL,Status");

        List<Future<?>> futures = new ArrayList<>();

        for (int i = 0; i < urls.size(); i++) {
            final int index = i + 1;
            final String url = urls.get(i);
            futures.add(executor.submit(() -> {
                WebDriver driver = null;
                try {
                    System.setProperty("webdriver.chrome.driver", "C:\\Users\\Gopalakrishnan\\Downloads\\134.0.6998.35 chromedriver-win64\\chromedriver-win64\\chromedriver.exe");
                    ChromeOptions options = new ChromeOptions();
                    options.addArguments("--headless", "--disable-gpu", "--no-sandbox");
                    driver = new ChromeDriver(options);

                    String[] entry = checkWithWebDriver(driver, url, index);
                    synchronized (pw) {
                        pw.println(String.join(",", entry));
                        pw.flush();
                    }
                    logEntries.add(entry);
                    statusCount.merge(entry[2], 1, Integer::sum);
                } catch (Exception e) {
                    String timestamp = getTimestamp();
                    String errorMsg = "Error: " + e.getMessage();
                    String[] entry = new String[]{timestamp, url, errorMsg};
                    synchronized (pw) {
                        pw.println(String.join(",", entry));
                        pw.flush();
                    }
                    logEntries.add(entry);
                    System.err.printf("%d. [%s] %s -> %s\n", index, timestamp, url, errorMsg);
                } finally {
                    if (driver != null) driver.quit();
                }
            }));
        }

        for (Future<?> future : futures) {
            future.get();
        }

        pw.println();
        pw.println("Summary");
        pw.println("Total URLs," + urls.size());
        pw.println("Error URLs (404 or No Result)," + statusCount.getOrDefault("404 or No Result", 0));
        pw.println("Successful URLs," + statusCount.getOrDefault("OK", 0));
        pw.close();
        executor.shutdown();
    }

    public static String[] checkWithWebDriver(WebDriver driver, String url, int index) {
        try {
            driver.get(url);
            Thread.sleep(2000);

            boolean notFound = driver.findElements(By.xpath("//p[contains(text(),'No Results Found! Please Type Again')]")).size() > 0 ||
                    driver.findElements(By.xpath("//div[contains(text(),'What do you hate more than a broken lipstick? A 404 error like this one!')]")).size() > 0;

            String status = notFound ? "404 or No Result" : "OK";
            String timestamp = getTimestamp();

            System.out.printf("%d. [%s] %s -> %s\n", index, timestamp, url, status);
            return new String[]{timestamp, url, status};
        } catch (Exception e) {
            String timestamp = getTimestamp();
            String errorMsg = "Error: " + e.getMessage();
            System.err.printf("%d. [%s] %s -> %s\n", index, timestamp, url, errorMsg);
            return new String[]{timestamp, url, errorMsg};
        }
    }

    public static void writeJsonReport(String fileName, List<String[]> rows) throws IOException {
        try (PrintWriter pw = new PrintWriter(new FileWriter(fileName))) {
            pw.println("[");
            for (int i = 0; i < rows.size(); i++) {
                String[] row = rows.get(i);
                pw.printf("  {\"timestamp\":\"%s\", \"url\":\"%s\", \"status\":\"%s\"}%s\n",
                        row[0], row[1], row[2], (i < rows.size() - 1 ? "," : ""));
            }
            pw.println("]");
        }
    }

    public static void writeXmlReport(String fileName, List<String[]> rows) throws Exception {
        DocumentBuilderFactory docFactory = DocumentBuilderFactory.newInstance();
        DocumentBuilder docBuilder = docFactory.newDocumentBuilder();
        Document doc = docBuilder.newDocument();
        Element root = doc.createElement("report");
        doc.appendChild(root);

        for (String[] row : rows) {
            Element entry = doc.createElement("entry");

            Element time = doc.createElement("timestamp");
            time.appendChild(doc.createTextNode(row[0]));
            entry.appendChild(time);

            Element url = doc.createElement("url");
            url.appendChild(doc.createTextNode(row[1]));
            entry.appendChild(url);

            Element status = doc.createElement("status");
            status.appendChild(doc.createTextNode(row[2]));
            entry.appendChild(status);

            root.appendChild(entry);
        }

        TransformerFactory transformerFactory = TransformerFactory.newInstance();
        Transformer transformer = transformerFactory.newTransformer();
        DOMSource source = new DOMSource(doc);
        StreamResult result = new StreamResult(new File(fileName));
        transformer.transform(source, result);
    }

    public static void writeHtmlReport(String fileName, List<String[]> rows) throws IOException {
        try (PrintWriter pw = new PrintWriter(new FileWriter(fileName))) {
            pw.println("<html><head><title>URL Report</title><style>table{border-collapse:collapse;}td,th{border:1px solid #ccc;padding:8px;}th{background:#eee;}</style></head><body>");
            pw.println("<h2>URL Status Report</h2>");
            pw.println("<table><tr><th>Timestamp</th><th>URL</th><th>Status</th></tr>");
            for (String[] row : rows) {
                String color = row[2].contains("404") ? "red" : "green";
                pw.printf("<tr><td>%s</td><td><a href=\"%s\">%s</a></td><td style=\"color:%s\">%s</td></tr>\n",
                        row[0], row[1], row[1], color, row[2]);
            }
            pw.println("</table></body></html>");
        }
    }

    public static String getTimestamp() {
        return LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"));
    }
}






















//import org.openqa.selenium.*;
//import org.openqa.selenium.chrome.ChromeDriver;
//import org.openqa.selenium.chrome.ChromeOptions;
//import org.w3c.dom.Document;
//import org.w3c.dom.Element;
//import org.w3c.dom.NodeList;
//
//import javax.xml.parsers.DocumentBuilder;
//import javax.xml.parsers.DocumentBuilderFactory;
//import javax.xml.transform.Transformer;
//import javax.xml.transform.TransformerFactory;
//import javax.xml.transform.dom.DOMSource;
//import javax.xml.transform.stream.StreamResult;
//import java.io.*;
//import java.net.URL;
//import java.net.URLConnection;
//import java.time.LocalDateTime;
//import java.time.format.DateTimeFormatter;
//import java.util.*;
//import java.util.concurrent.ConcurrentHashMap;
//import java.util.concurrent.ExecutorService;
//import java.util.concurrent.Executors;
//import java.util.concurrent.Future;
//
//public class URLStatusChecker {
//    private static final Set<String> visited = ConcurrentHashMap.newKeySet();
//    private static final List<String> finalUrls = Collections.synchronizedList(new ArrayList<>());
//    private static final int THREAD_COUNT = 10;
//
//    public static void main(String[] args) throws Exception {
//        String rootSitemap = "https://www.ssbeauty.in/sitemap_pdp.xml";
//        String statusReportFile = "pdp_url_status_report.csv";
//        System.out.println("Starting sitemap crawler and URL checker...\n");
//
//        try {
//            crawlSitemap(rootSitemap);
//            System.out.println("Sitemap crawl complete. Total URLs: " + finalUrls.size());
//
//            generateStatusReportParallel(finalUrls, statusReportFile);
//        } catch (Exception e) {
//            System.err.println("Error during main execution: " + e.getMessage());
//            e.printStackTrace();
//        }
//    }
//
//    public static void crawlSitemap(String sitemapUrl) throws Exception {
//        if (!visited.add(sitemapUrl)) return;
//
//        System.out.println("Crawling: " + sitemapUrl);
//        try {
//            DocumentBuilderFactory dbFactory = DocumentBuilderFactory.newInstance();
//            dbFactory.setNamespaceAware(true);
//            DocumentBuilder dBuilder = dbFactory.newDocumentBuilder();
//
//            URLConnection conn = new URL(sitemapUrl).openConnection();
//            conn.setConnectTimeout(5000);
//            conn.setReadTimeout(10000);
//            InputStream stream = conn.getInputStream();
//
//            Document doc = dBuilder.parse(stream);
//            doc.getDocumentElement().normalize();
//
//            NodeList locTags = doc.getElementsByTagNameNS("*", "loc");
//
//            for (int i = 0; i < locTags.getLength(); i++) {
//                String url = locTags.item(i).getTextContent().trim();
//                if (url.endsWith(".xml")) {
//                    crawlSitemap(url);
//                } else {
//                    finalUrls.add(url);
//                }
//            }
//        } catch (Exception e) {
//            System.err.println("Failed to load sitemap: " + sitemapUrl);
//            e.printStackTrace();
//        }
//    }
//
//    public static void generateStatusReportParallel(List<String> urls, String csvFile) throws Exception {
//        ExecutorService executor = Executors.newFixedThreadPool(THREAD_COUNT);
//        List<String[]> logEntries = Collections.synchronizedList(new ArrayList<>());
//        Map<String, Integer> statusCount = new ConcurrentHashMap<>();
//
//        List<Future<?>> futures = new ArrayList<>();
//
//        for (int i = 0; i < urls.size(); i++) {
//            final int index = i + 1;
//            final String url = urls.get(i);
//            futures.add(executor.submit(() -> {
//                WebDriver driver = null;
//                try {
//                    System.setProperty("webdriver.chrome.driver", "C:\\Users\\Gopalakrishnan\\Downloads\\134.0.6998.35 chromedriver-win64\\chromedriver-win64\\chromedriver.exe");
//                    ChromeOptions options = new ChromeOptions();
//                    options.addArguments("--headless", "--disable-gpu", "--no-sandbox");
//                    driver = new ChromeDriver(options);
//
//                    String[] entry = checkWithWebDriver(driver, url, index);
//                    logEntries.add(entry);
//                    statusCount.merge(entry[2], 1, Integer::sum);
//                } catch (Exception e) {
//                    String timestamp = getTimestamp();
//                    String errorMsg = "Error: " + e.getMessage();
//                    logEntries.add(new String[]{timestamp, url, errorMsg});
//                    System.err.printf("%d. [%s] %s -> %s\n", index, timestamp, url, errorMsg);
//                } finally {
//                    if (driver != null) driver.quit();
//                }
//            }));
//        }
//
//        for (Future<?> future : futures) {
//            future.get();
//        }
//
//        executor.shutdown();
//
//        writeCsvReport(csvFile, logEntries);
//        writeJsonReport("pdp_url_status_report.json", logEntries);
//        writeXmlReport("pdp_url_status_report.xml", logEntries);
//        writeHtmlReport("pdp_url_status_report.html", logEntries);
//
//        System.out.println("\nSummary:");
//        System.out.println("Total URLs       : " + urls.size());
//        System.out.println("Error URLs (404) : " + statusCount.getOrDefault("404 or No Result", 0));
//        System.out.println("Successful URLs  : " + statusCount.getOrDefault("OK", 0));
//    }
//
//    public static String[] checkWithWebDriver(WebDriver driver, String url, int index) {
//        try {
//            driver.get(url);
//            Thread.sleep(2000);
//
//            boolean notFound = driver.findElements(By.xpath("//p[contains(text(),'No Results Found! Please Type Again')]")).size() > 0 ||
//                    driver.findElements(By.xpath("//div[contains(text(),'What do you hate more than a broken lipstick? A 404 error like this one!')]")).size() > 0;
//
//            String status = notFound ? "404 or No Result" : "OK";
//            String timestamp = getTimestamp();
//
//            System.out.printf("%d. [%s] %s -> %s\n", index, timestamp, url, status);
//            return new String[]{timestamp, url, status};
//        } catch (Exception e) {
//            String timestamp = getTimestamp();
//            String errorMsg = "Error: " + e.getMessage();
//            System.err.printf("%d. [%s] %s -> %s\n", index, timestamp, url, errorMsg);
//            return new String[]{timestamp, url, errorMsg};
//        }
//    }
//
//    public static void writeCsvReport(String fileName, List<String[]> rows) throws IOException {
//        int totalUrls = rows.size();
//        int errorCount = 0;
//        int okCount = 0;
//
//        for (String[] row : rows) {
//            if (row[2].equalsIgnoreCase("OK")) {
//                okCount++;
//            } else if (row[2].equalsIgnoreCase("404 or No Result")) {
//                errorCount++;
//            }
//        }
//
//        try (PrintWriter pw = new PrintWriter(new FileWriter(fileName))) {
//            pw.println("Timestamp,URL,Status");
//            for (String[] row : rows) {
//                pw.println(String.join(",", row));
//            }
//
//            pw.println();
//            pw.println("Summary");
//            pw.println("Total URLs," + totalUrls);
//            pw.println("Error URLs (404 or No Result)," + errorCount);
//            pw.println("Successful URLs," + okCount);
//        }
//    }
//
//
//    public static void writeJsonReport(String fileName, List<String[]> rows) throws IOException {
//        try (PrintWriter pw = new PrintWriter(new FileWriter(fileName))) {
//            pw.println("[");
//            for (int i = 0; i < rows.size(); i++) {
//                String[] row = rows.get(i);
//                pw.printf("  {\"timestamp\":\"%s\", \"url\":\"%s\", \"status\":\"%s\"}%s\n",
//                        row[0], row[1], row[2], (i < rows.size() - 1 ? "," : ""));
//            }
//            pw.println("]");
//        }
//    }
//
//    public static void writeXmlReport(String fileName, List<String[]> rows) throws Exception {
//        DocumentBuilderFactory docFactory = DocumentBuilderFactory.newInstance();
//        DocumentBuilder docBuilder = docFactory.newDocumentBuilder();
//        Document doc = docBuilder.newDocument();
//        Element root = doc.createElement("report");
//        doc.appendChild(root);
//
//        for (String[] row : rows) {
//            Element entry = doc.createElement("entry");
//
//            Element time = doc.createElement("timestamp");
//            time.appendChild(doc.createTextNode(row[0]));
//            entry.appendChild(time);
//
//            Element url = doc.createElement("url");
//            url.appendChild(doc.createTextNode(row[1]));
//            entry.appendChild(url);
//
//            Element status = doc.createElement("status");
//            status.appendChild(doc.createTextNode(row[2]));
//            entry.appendChild(status);
//
//            root.appendChild(entry);
//        }
//
//        TransformerFactory transformerFactory = TransformerFactory.newInstance();
//        Transformer transformer = transformerFactory.newTransformer();
//        DOMSource source = new DOMSource(doc);
//        StreamResult result = new StreamResult(new File(fileName));
//        transformer.transform(source, result);
//    }
//
//    public static void writeHtmlReport(String fileName, List<String[]> rows) throws IOException {
//        try (PrintWriter pw = new PrintWriter(new FileWriter(fileName))) {
//            pw.println("<html><head><title>URL Report</title><style>table{border-collapse:collapse;}td,th{border:1px solid #ccc;padding:8px;}th{background:#eee;}</style></head><body>");
//            pw.println("<h2>URL Status Report</h2>");
//            pw.println("<table><tr><th>Timestamp</th><th>URL</th><th>Status</th></tr>");
//            for (String[] row : rows) {
//                String color = row[2].contains("404") ? "red" : "green";
//                pw.printf("<tr><td>%s</td><td><a href=\"%s\">%s</a></td><td style=\"color:%s\">%s</td></tr>\n",
//                        row[0], row[1], row[1], color, row[2]);
//            }
//            pw.println("</table></body></html>");
//        }
//    }
//
//    public static String getTimestamp() {
//        return LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"));
//    }
//}
