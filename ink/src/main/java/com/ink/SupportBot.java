package com.ink;
import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.*;

public class SupportBot {

    private static final String API_KEY = "API_KEY_HERE";
    private static final String API_URL = "https://generativelanguage.googleapis.com/v1beta/models/gemini-2.0-flash:generateContent";
    
    private static final List<JSONObject> conversationHistory = new ArrayList<>();
    private static final HttpClient client = HttpClient.newHttpClient();

    public static void main(String[] args) throws IOException, InterruptedException {
        Scanner scanner = new Scanner(System.in);
        System.out.println("--- Support System Initialized ---");
        System.out.println("Ask about Technical issues (API, Login) or Billing (Refunds, Plans).");

        while (true) {
            System.out.print("\nUser: ");
            String userInput = scanner.nextLine();
            if (userInput.equalsIgnoreCase("exit")) break;

            addToHistory("user", userInput);

            String agentType = classifyIntent(userInput);
            
            String response;
            if (agentType.equals("TECHNICAL")) {
                System.out.println("[System] Routing to Technical Specialist...");
                response = runTechAgent(userInput);
            } else if (agentType.equals("BILLING")) {
                System.out.println("[System] Routing to Billing Specialist...");
                response = runBillingAgent();
            } else {
                response = simpleLLMCall(conversationHistory, "You are a helpful assistant. If the user asks for support, guide them to ask about technical or billing topics.");
            }

            addToHistory("assistant", response);
            System.out.println("Agent: " + response);
        }
        scanner.close();
        System.out.println("--- Support System Terminated ---");
    }

    private static String classifyIntent(String input) {
        List<JSONObject> routerMessages = new ArrayList<>();
        routerMessages.add(new JSONObject().put("role", "system")
                .put("content", "You are a Router. Analyze the latest user message and history. " +
                        "Return strictly one word: 'TECHNICAL' (for errors, login, API, bugs), " +
                        "'BILLING' (for refunds, payments, plans, costs), or 'GENERAL' (for greetings, unclear)."));
        
        int histSize = conversationHistory.size();
        if(histSize > 0) routerMessages.add(conversationHistory.get(histSize - 1));

        String result = simpleLLMCall(routerMessages, null).trim().toUpperCase();
        
        if (result.contains("TECHNICAL")) return "TECHNICAL";
        if (result.contains("BILLING")) return "BILLING";
        return "GENERAL";
    }

    private static String runTechAgent(String query) {
        String context = retrieveDocuments(query);

        String systemPrompt = "You are Agent A, a Technical Specialist. " +
                "Answer the user strictly using the following documentation snippets. " +
                "If the answer is not in the text below, state that you don't have that information. Do not guess.\n\n" +
                "Documentation Sources:\n" + context;

        List<JSONObject> agentMessages = new ArrayList<>(conversationHistory);
        agentMessages.add(0, new JSONObject().put("role", "system").put("content", systemPrompt));

        return simpleLLMCall(agentMessages, null);
    }

    private static String retrieveDocuments(String query) {
        Map<String, String> docs = new HashMap<>();
        docs.put("Login Troubleshooting", "Error 500 on login usually means the auth token is expired. Users should clear cache and retry. If 'User Locked' appears, wait 15 minutes.");
        docs.put("API Integration", "The API endpoint is /v1/data. Headers must include 'X-API-Key'. Rate limit is 100 requests per minute. Returns JSON format.");
        docs.put("System Requirements", "The application requires Java 17+, 8GB RAM, and port 8080 open. It does not support Windows 7.");

        StringBuilder retrieved = new StringBuilder();
        String lowerQuery = query.toLowerCase();

        for (Map.Entry<String, String> doc : docs.entrySet()) {
            if (containsKeywords(lowerQuery, doc.getKey()) || containsKeywords(lowerQuery, doc.getValue())) {
                retrieved.append("--- SOURCE: ").append(doc.getKey()).append(" ---\n");
                retrieved.append(doc.getValue()).append("\n\n");
            }
        }

        if (retrieved.length() == 0) return "No relevant documentation found in local knowledge base.";
        return retrieved.toString();
    }
    
    private static boolean containsKeywords(String query, String text) {
        String[] qWords = query.split("\\s+");
        String textLower = text.toLowerCase();
        for(String w : qWords) {
            if(w.length() > 3 && textLower.contains(w)) return true;
        }
        return false;
    }

    private static String runBillingAgent() {
        List<JSONObject> messages = new ArrayList<>(conversationHistory);
        messages.add(0, new JSONObject().put("role", "system")
                .put("content", "You are Agent B, a Billing Specialist. " + 
                    "Collect necessary info from the user (Plan, Price) via text."));
        
        return simpleLLMCall(messages, null); 
    }

    private static void addToHistory(String role, String content) {
        JSONObject msg = new JSONObject();
        msg.put("role", role);
        msg.put("content", content);
        conversationHistory.add(msg);
    }

    private static String simpleLLMCall(List<JSONObject> messages, String systemOverride) {
        List<JSONObject> payloadMsgs = new ArrayList<>(messages);
        if (systemOverride != null) {
            payloadMsgs.add(0, new JSONObject().put("role", "system").put("content", systemOverride));
        }
        JSONObject response = callGemini(payloadMsgs, null);
        return response.getJSONArray("choices").getJSONObject(0).getJSONObject("message").getString("content");
    }

    private static JSONObject callGemini(List<JSONObject> messages, JSONArray tools) {
    try {
        JSONObject body = new JSONObject();
        JSONArray contents = new JSONArray();
        JSONObject systemInstruction = null;

        for (JSONObject msg : messages) {
            String role = msg.getString("role");
            String content = msg.has("content") ? msg.getString("content") : "";

            if (role.equals("system")) {
                systemInstruction = new JSONObject()
                    .put("parts", new JSONObject().put("text", content));
            } else {
                String geminiRole = role.equals("assistant") ? "model" : "user";
                
                JSONObject part = new JSONObject().put("text", content);
                
                if (role.equals("tool")) {
                    geminiRole = "function";
                    part.put("text", "Tool Output: " + content); 
                    geminiRole = "user";
                }

                contents.put(new JSONObject()
                        .put("role", geminiRole)
                        .put("parts", new JSONArray().put(part)));
            }
        }

        body.put("contents", contents);
        if (systemInstruction != null) {
            body.put("system_instruction", systemInstruction);
        }

        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(API_URL))
                .header("Content-Type", "application/json")
                .header("x-goog-api-key", API_KEY)
                .POST(HttpRequest.BodyPublishers.ofString(body.toString()))
                .build();

        HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());

        if (response.statusCode() != 200) {
            System.err.println("API Error: " + response.body());
            return new JSONObject().put("error", "API Error");
        }

        JSONObject jsonResponse = new JSONObject(response.body());
        String textResponse = "";
        try {
            textResponse = jsonResponse.getJSONArray("candidates")
                    .getJSONObject(0)
                    .getJSONObject("content")
                    .getJSONArray("parts")
                    .getJSONObject(0)
                    .getString("text");
        } catch (Exception e) {
            textResponse = "Error parsing Gemini response.";
        }

        JSONObject fakeChoice = new JSONObject();
        JSONObject fakeMessage = new JSONObject();
        fakeMessage.put("role", "assistant");
        fakeMessage.put("content", textResponse);
        fakeChoice.put("message", fakeMessage);

        return new JSONObject().put("choices", new JSONArray().put(fakeChoice));

    } catch (Exception e) {
        e.printStackTrace();
        return new JSONObject();
    }
}
}