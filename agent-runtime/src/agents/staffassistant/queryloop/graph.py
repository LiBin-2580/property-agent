"""One role-independent reason / execute-tool loop for the staff chat."""

from collections.abc import Awaitable, Callable, Mapping

from langgraph.graph import END, START, StateGraph

from agents.staffassistant.queryloop.demo import non_query_guidance, unsupported_receipt_scope
from agents.staffassistant.queryloop.nodes import Executor, Gateway, Nodes, State
from agents.staffassistant.queryloop.pricing import TokenPrice
from agents.staffassistant.queryloop.state import Run
from model_gateway.contracts import ModelBinding


def build_query_loop_graph(
    gateway: Gateway, executor: Executor, verify: Callable[[Run], None],
    verify_summary: Callable[[Run, ModelBinding], None] | None = None,
    *, prices: Mapping[str, TokenPrice] | None = None,
) -> Callable[[Run], Awaitable[None]]:
    nodes = Nodes(gateway, executor, verify, verify_summary, prices=prices)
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
        if run.running and (guidance := unsupported_receipt_scope(run.request.question)):
            run.finish(guidance)
            return
        if run.request.demo_mode and run.running and (
            guidance := non_query_guidance(run, include_capability=False)
        ):
            run.finish(guidance)
            return
        await nodes.summarize(run)
        if not run.running:
            return
        state: State = {"run": run, "decision": None}
        await compiled.ainvoke(state, config={"recursion_limit": 2 * run.catalog.max_steps + 4})

    return execute
