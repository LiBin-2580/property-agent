"""One role-independent reason / execute-tool loop for the staff chat."""

from collections.abc import Awaitable, Callable

from langgraph.graph import END, START, StateGraph

from agents.staffassistant.queryloop.nodes import Executor, Gateway, Nodes, State
from agents.staffassistant.queryloop.state import Run


def build_query_loop_graph(
    gateway: Gateway, executor: Executor, verify: Callable[[Run], None]
) -> Callable[[Run], Awaitable[None]]:
    nodes = Nodes(gateway, executor, verify)
    graph = StateGraph(State)
    graph.add_node("reason", nodes.reason)
    graph.add_node("execute_tool", nodes.execute)
    graph.add_edge(START, "reason")
    graph.add_conditional_edges(
        "reason",
        lambda s: "execute_tool" if s["decision"] is not None else "end",
        {"execute_tool": "execute_tool", "end": END},
    )
    graph.add_edge("execute_tool", "reason")
    compiled = graph.compile()

    async def execute(run: Run) -> None:
        state: State = {"run": run, "decision": None}
        await compiled.ainvoke(state, config={"recursion_limit": 2 * run.catalog.max_steps + 4})

    return execute
