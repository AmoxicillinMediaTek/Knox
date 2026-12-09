package com.knox.app.tools

import com.knox.app.data.export.KnoxJson
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.jsonArray

/** JSON tool definitions sent to OpenAI-compatible providers. */
private val TOOL_DEFINITIONS_JSON = """
[
  {"type":"function","function":{"name":"bash","description":"Run a shell command in Alpine Linux, starting in /workspace. Each call is a new shell; chain steps with &&.","parameters":{"type":"object","properties":{"command":{"type":"string","description":"Shell command to run"},"timeout_seconds":{"type":"integer","description":"Timeout in seconds (default 60, max 300)"}},"required":["command"]}}},
  {"type":"function","function":{"name":"read","description":"Read a text file from the workspace.","parameters":{"type":"object","properties":{"path":{"type":"string","description":"Path relative to the workspace"},"offset":{"type":"integer","description":"First line to read (0-based)"},"limit":{"type":"integer","description":"Maximum number of lines"}},"required":["path"]}}},
  {"type":"function","function":{"name":"write","description":"Write a file in the workspace (creates parent folders). Max 2 MB.","parameters":{"type":"object","properties":{"path":{"type":"string"},"content":{"type":"string"}},"required":["path","content"]}}},
  {"type":"function","function":{"name":"edit","description":"Replace text in a workspace file. Fails if oldText is missing or occurs more than once unless replace_all is true.","parameters":{"type":"object","properties":{"path":{"type":"string"},"oldText":{"type":"string"},"newText":{"type":"string"},"replace_all":{"type":"boolean"}},"required":["path","oldText","newText"]}}},
  {"type":"function","function":{"name":"present_files","description":"Present workspace files to the user as file cards.","parameters":{"type":"object","properties":{"paths":{"type":"array","items":{"type":"string"}}},"required":["paths"]}}},
  {"type":"function","function":{"name":"web_search","description":"Search the web and get result titles, URLs and snippets, plus a short abstract when available. Use it for current events and facts you are unsure about. It does not return full pages.","parameters":{"type":"object","properties":{"query":{"type":"string","description":"Search query"},"max_results":{"type":"integer","description":"Number of results, 1 to 10, default 5"}},"required":["query"]}}},
  {"type":"function","function":{"name":"web_fetch","description":"Fetch one web page or text file by URL and return its readable text (headings, lists, code, tables), not raw HTML. Use it after web_search to read a result. If truncated is true, call again with start_index set to next_start_index to continue. It does not run JavaScript and cannot open PDFs, images or pages on local networks.","parameters":{"type":"object","properties":{"url":{"type":"string","description":"Full http or https URL"},"max_chars":{"type":"integer","description":"Max characters to return, 500 to 16000, default 8000"},"start_index":{"type":"integer","description":"Character offset to continue from, default 0"},"include_links":{"type":"boolean","description":"Keep links as markdown, default false"}},"required":["url"]}}}
]
"""

fun toolDefinitions(): JsonArray = KnoxJson.parseToJsonElement(TOOL_DEFINITIONS_JSON).jsonArray
