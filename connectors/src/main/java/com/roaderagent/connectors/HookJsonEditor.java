package com.roaderagent.connectors;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

/**
 * Marker-aware hook JSON editing. Only entries whose command carries the RoaderAgent marker
 * and the exact connector id are removed; all other hooks, status lines and settings survive
 * byte-for-byte at the JSON value level.
 */
final class HookJsonEditor
{
    private HookJsonEditor()
    {
    }

    static ObjectNode handler(HookCommand command)
    {
        ObjectNode handler = com.roaderagent.core.util.Json.mapper().createObjectNode();
        handler.put("type", "command");
        handler.put("command", command.eventExecutable());
        ArrayNode args = handler.putArray("args");
        command.hookArgs().forEach(args::add);
        handler.put("timeout", 5);
        return handler;
    }

    static ObjectNode codexHandler(HookCommand command)
    {
        ObjectNode handler = com.roaderagent.core.util.Json.mapper().createObjectNode();
        handler.put("type", "command");
        handler.put("command", command.eventCommand());
        handler.put("commandWindows", command.eventCommandPowerShell());
        handler.put("timeout", 5);
        return handler;
    }

    static boolean isOurs(JsonNode handler, String connectorId)
    {
        if (handler == null || !handler.isObject())
        {
            return false;
        }
        StringBuilder text = new StringBuilder();
        JsonNode command = handler.get("command");
        if (command != null && command.isTextual())
        {
            text.append(command.asText()).append(' ');
        }
        JsonNode commandWindows = handler.get("commandWindows");
        if (commandWindows != null && commandWindows.isTextual())
        {
            text.append(commandWindows.asText()).append(' ');
        }
        JsonNode args = handler.get("args");
        if (args != null && args.isArray())
        {
            for (JsonNode arg : args)
            {
                if (arg.isTextual())
                {
                    text.append(arg.asText()).append(' ');
                }
            }
        }
        String combined = text.toString();
        return combined.toLowerCase(java.util.Locale.ROOT).contains(HookCommand.MARKER)
                && combined.contains(connectorId)
                && combined.contains("--agent");
    }

    static ObjectNode hooksRoot(ObjectNode root)
    {
        JsonNode hooks = root.get("hooks");
        if (hooks == null || hooks.isNull())
        {
            return root.putObject("hooks");
        }
        if (!hooks.isObject())
        {
            throw new IllegalStateException("hooks 字段不是对象，拒绝修改");
        }
        return (ObjectNode) hooks;
    }

    static int addHandler(ObjectNode root, String eventName, boolean matchAll, HookCommand command)
    {
        return addHandler(root, eventName, matchAll, command, false);
    }

    static int addHandler(
            ObjectNode root,
            String eventName,
            boolean matchAll,
            HookCommand command,
            boolean codex)
    {
        ObjectNode hooks = hooksRoot(root);
        JsonNode existing = hooks.get(eventName);
        ArrayNode groups;
        if (existing == null || existing.isNull())
        {
            groups = hooks.putArray(eventName);
        }
        else if (existing.isArray())
        {
            groups = (ArrayNode) existing;
        }
        else
        {
            throw new IllegalStateException(eventName + " 字段不是数组，拒绝修改");
        }
        for (JsonNode group : groups)
        {
            JsonNode handlers = group.get("hooks");
            if (handlers != null && handlers.isArray())
            {
                for (JsonNode handler : handlers)
                {
                    if (isOurs(handler, command.connectorId()))
                    {
                        return 0;
                    }
                }
            }
            else if (isOurs(group, command.connectorId()))
            {
                return 0;
            }
        }
        ObjectNode group = groups.addObject();
        if (matchAll)
        {
            group.put("matcher", "*");
        }
        group.putArray("hooks").add(codex ? codexHandler(command) : handler(command));
        return 1;
    }

    /**
     * Rewrites existing RoaderAgent handlers to the current command shape. This is used on
     * upgrade so an older entry gains the registration root and other new options. It never
     * touches other tools' hooks.
     *
     * @param root configuration root
     * @param command current command
     * @param codex whether the Codex single-string command shape is used
     * @return number of handlers updated
     */
    static int updateOurHandlers(ObjectNode root, HookCommand command, boolean codex)
    {
        JsonNode hooks = root.get("hooks");
        if (hooks == null || !hooks.isObject())
        {
            return 0;
        }
        int updated = 0;
        Iterator<JsonNode> events = hooks.elements();
        while (events.hasNext())
        {
            JsonNode event = events.next();
            if (!event.isArray())
            {
                continue;
            }
            for (JsonNode group : event)
            {
                JsonNode handlers = group.get("hooks");
                if (handlers == null || !handlers.isArray())
                {
                    continue;
                }
                for (JsonNode handler : handlers)
                {
                    if (!isOurs(handler, command.connectorId()) || !(handler instanceof ObjectNode))
                    {
                        continue;
                    }
                    ObjectNode node = (ObjectNode) handler;
                    if (codex)
                    {
                        String commandText = command.eventCommand();
                        String windowsText = command.eventCommandPowerShell();
                        if (commandText.equals(node.path("command").asText())
                                && windowsText.equals(node.path("commandWindows").asText()))
                        {
                            continue;
                        }
                        node.put("command", commandText);
                        node.put("commandWindows", windowsText);
                        node.remove("args");
                    }
                    else
                    {
                        if (command.eventExecutable().equals(node.path("command").asText())
                                && sameArgs(node.path("args"), command))
                        {
                            continue;
                        }
                        node.put("command", command.eventExecutable());
                        ArrayNode args = node.putArray("args");
                        command.hookArgs().forEach(args::add);
                    }
                    updated++;
                }
            }
        }
        return updated;
    }

    private static boolean sameArgs(JsonNode args, HookCommand command)
    {
        List<String> desired = command.hookArgs();
        if (args == null || !args.isArray() || args.size() != desired.size())
        {
            return false;
        }
        for (int index = 0; index < desired.size(); index++)
        {
            if (!desired.get(index).equals(args.get(index).asText()))
            {
                return false;
            }
        }
        return true;
    }

    static int removeHandlers(ObjectNode root, String connectorId)
    {
        JsonNode hooks = root.get("hooks");
        if (hooks == null || !hooks.isObject())
        {
            return 0;
        }
        int removed = 0;
        ObjectNode hooksObject = (ObjectNode) hooks;
        List<String> emptiedEvents = new ArrayList<>();
        Iterator<Map.Entry<String, JsonNode>> eventIterator = hooksObject.fields();
        while (eventIterator.hasNext())
        {
            Map.Entry<String, JsonNode> eventEntry = eventIterator.next();
            if (!eventEntry.getValue().isArray())
            {
                continue;
            }
            ArrayNode groups = (ArrayNode) eventEntry.getValue();
            Iterator<JsonNode> groupIterator = groups.elements();
            List<JsonNode> keepGroups = new ArrayList<>();
            while (groupIterator.hasNext())
            {
                JsonNode group = groupIterator.next();
                if (group == null || !group.isObject())
                {
                    keepGroups.add(group);
                    continue;
                }
                JsonNode handlers = group.get("hooks");
                if (handlers == null || !handlers.isArray())
                {
                    if (isOurs(group, connectorId))
                    {
                        removed++;
                    }
                    else
                    {
                        keepGroups.add(group);
                    }
                    continue;
                }
                ArrayNode handlersArray = (ArrayNode) handlers;
                List<JsonNode> keepHandlers = new ArrayList<>();
                for (JsonNode handler : handlersArray)
                {
                    if (isOurs(handler, connectorId))
                    {
                        removed++;
                    }
                    else
                    {
                        keepHandlers.add(handler);
                    }
                }
                if (keepHandlers.isEmpty())
                {
                    continue;
                }
                ObjectNode groupCopy = ((ObjectNode) group).deepCopy();
                ArrayNode newHandlers = groupCopy.putArray("hooks");
                keepHandlers.forEach(newHandlers::add);
                keepGroups.add(groupCopy);
            }
            ArrayNode rebuilt = groups.arrayNode();
            keepGroups.forEach(rebuilt::add);
            if (rebuilt.isEmpty())
            {
                emptiedEvents.add(eventEntry.getKey());
            }
            else
            {
                hooksObject.set(eventEntry.getKey(), rebuilt);
            }
        }
        emptiedEvents.forEach(hooksObject::remove);
        if (hooksObject.isEmpty())
        {
            root.remove("hooks");
            if (root.isEmpty())
            {
                // Keep an empty object rather than writing an invalid empty file.
            }
        }
        return removed;
    }

    static boolean containsOurHook(ObjectNode root, String connectorId)
    {
        JsonNode hooks = root.get("hooks");
        if (hooks == null || !hooks.isObject())
        {
            return false;
        }
        Iterator<JsonNode> events = hooks.elements();
        while (events.hasNext())
        {
            JsonNode event = events.next();
            if (!event.isArray())
            {
                continue;
            }
            for (JsonNode group : event)
            {
                JsonNode handlers = group.get("hooks");
                if (handlers != null && handlers.isArray())
                {
                    for (JsonNode handler : handlers)
                    {
                        if (isOurs(handler, connectorId))
                        {
                            return true;
                        }
                    }
                }
            }
        }
        return false;
    }
}
